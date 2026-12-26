package kube

import (
	"bytes"
	"context"
	"crypto/tls"
	"crypto/x509"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/url"
	"os"
	"strings"
	"time"
)

const serviceAccount = "/var/run/secrets/kubernetes.io/serviceaccount"

var (
	ErrNotFound = errors.New("not found")
	ErrConflict = errors.New("conflict")
)

type Client struct {
	Host      string
	HTTP      *http.Client
	TokenFile string
	Token     string
}

func InCluster() (*Client, error) {
	host, port := os.Getenv("KUBERNETES_SERVICE_HOST"), os.Getenv("KUBERNETES_SERVICE_PORT")
	if host == "" || port == "" {
		return nil, errors.New("not running in a cluster")
	}
	ca, err := os.ReadFile(serviceAccount + "/ca.crt")
	if err != nil {
		return nil, err
	}
	pool := x509.NewCertPool()
	if !pool.AppendCertsFromPEM(ca) {
		return nil, errors.New("no cluster CA")
	}
	transport := &http.Transport{TLSClientConfig: &tls.Config{RootCAs: pool, MinVersion: tls.VersionTLS12}}
	return &Client{
		Host:      "https://" + net.JoinHostPort(host, port),
		HTTP:      &http.Client{Transport: transport, Timeout: 30 * time.Second},
		TokenFile: serviceAccount + "/token",
	}, nil
}

func (c *Client) token() (string, error) {
	if c.TokenFile == "" {
		return c.Token, nil
	}
	data, err := os.ReadFile(c.TokenFile)
	return strings.TrimSpace(string(data)), err
}

func (c *Client) Do(ctx context.Context, method, path, contentType string, in, out any) error {
	var body io.Reader
	if in != nil {
		data, err := json.Marshal(in)
		if err != nil {
			return err
		}
		body = bytes.NewReader(data)
	}
	req, err := http.NewRequestWithContext(ctx, method, c.Host+path, body)
	if err != nil {
		return err
	}
	token, err := c.token()
	if err != nil {
		return err
	}
	if token != "" {
		req.Header.Set("Authorization", "Bearer "+token)
	}
	req.Header.Set("Accept", "application/json")
	if in != nil {
		if contentType == "" {
			contentType = "application/json"
		}
		req.Header.Set("Content-Type", contentType)
	}
	res, err := c.HTTP.Do(req)
	if err != nil {
		return err
	}
	defer res.Body.Close()
	switch {
	case res.StatusCode == http.StatusNotFound:
		return ErrNotFound
	case res.StatusCode == http.StatusConflict:
		return ErrConflict
	case res.StatusCode >= 300:
		detail, _ := io.ReadAll(io.LimitReader(res.Body, 2048))
		return fmt.Errorf("%s %s returned %d: %s", method, path, res.StatusCode, bytes.TrimSpace(detail))
	}
	if out == nil {
		return nil
	}
	return json.NewDecoder(io.LimitReader(res.Body, 16<<20)).Decode(out)
}

type Meta struct {
	Name              string            `json:"name"`
	Namespace         string            `json:"namespace,omitempty"`
	Labels            map[string]string `json:"labels,omitempty"`
	Annotations       map[string]string `json:"annotations,omitempty"`
	ResourceVersion   string            `json:"resourceVersion,omitempty"`
	CreationTimestamp string            `json:"creationTimestamp,omitempty"`
}

type ProviderSpec struct {
	Type          string            `json:"type"`
	DefaultValues map[string]string `json:"defaultValues"`
}

type Provider struct {
	APIVersion string       `json:"apiVersion"`
	Kind       string       `json:"kind"`
	Metadata   Meta         `json:"metadata"`
	Spec       ProviderSpec `json:"spec"`
}

type Secret struct {
	APIVersion string            `json:"apiVersion"`
	Kind       string            `json:"kind"`
	Metadata   Meta              `json:"metadata"`
	Type       string            `json:"type,omitempty"`
	Data       map[string][]byte `json:"data,omitempty"`
}

type Store struct {
	Client          *Client
	Namespace       string
	SecretNamespace string
	Label           string
}

func (s *Store) providers() string {
	return "/apis/fluxcd.controlplane.io/v1/namespaces/" + s.Namespace + "/resourcesetinputproviders"
}

func (s *Store) secrets() string {
	return "/api/v1/namespaces/" + s.SecretNamespace + "/secrets"
}

func (s *Store) List(ctx context.Context) ([]Provider, error) {
	var list struct {
		Items []Provider `json:"items"`
	}
	err := s.Client.Do(ctx, http.MethodGet, s.providers()+"?labelSelector="+url.QueryEscape(s.Label), "", nil, &list)
	return list.Items, err
}

func (s *Store) Get(ctx context.Context, name string) (Provider, error) {
	var p Provider
	err := s.Client.Do(ctx, http.MethodGet, s.providers()+"/"+name, "", nil, &p)
	return p, err
}

func (s *Store) Create(ctx context.Context, p Provider) error {
	return s.Client.Do(ctx, http.MethodPost, s.providers(), "", p, nil)
}

func (s *Store) Update(ctx context.Context, p Provider) error {
	return s.Client.Do(ctx, http.MethodPut, s.providers()+"/"+p.Metadata.Name, "", p, nil)
}

func (s *Store) Delete(ctx context.Context, name string) error {
	err := s.Client.Do(ctx, http.MethodDelete, s.providers()+"/"+name, "", nil, nil)
	if errors.Is(err, ErrNotFound) {
		return nil
	}
	return err
}

func (s *Store) Secret(ctx context.Context, name string) (map[string]string, error) {
	var secret Secret
	if err := s.Client.Do(ctx, http.MethodGet, s.secrets()+"/"+name, "", nil, &secret); err != nil {
		return nil, err
	}
	out := make(map[string]string, len(secret.Data))
	for k, v := range secret.Data {
		out[k] = string(v)
	}
	return out, nil
}

func (s *Store) PutSecret(ctx context.Context, name string, labels, values map[string]string) error {
	data := make(map[string][]byte, len(values))
	for k, v := range values {
		data[k] = []byte(v)
	}
	secret := Secret{APIVersion: "v1", Kind: "Secret", Type: "Opaque", Data: data,
		Metadata: Meta{Name: name, Namespace: s.SecretNamespace, Labels: labels}}
	err := s.Client.Do(ctx, http.MethodPost, s.secrets(), "", secret, nil)
	if !errors.Is(err, ErrConflict) {
		return err
	}
	return s.Client.Do(ctx, http.MethodPut, s.secrets()+"/"+name, "", secret, nil)
}

func (s *Store) DeleteSecret(ctx context.Context, name string) error {
	err := s.Client.Do(ctx, http.MethodDelete, s.secrets()+"/"+name, "", nil, nil)
	if errors.Is(err, ErrNotFound) {
		return nil
	}
	return err
}

type ConfigMap struct {
	APIVersion string            `json:"apiVersion"`
	Kind       string            `json:"kind"`
	Metadata   Meta              `json:"metadata"`
	Data       map[string]string `json:"data,omitempty"`
}

type State struct {
	Client    *Client
	Namespace string
	Name      string

	version string
}

func (s *State) configMaps() string {
	return "/api/v1/namespaces/" + s.Namespace + "/configmaps"
}

func (s *State) Load(ctx context.Context) (map[string]string, error) {
	var m ConfigMap
	err := s.Client.Do(ctx, http.MethodGet, s.configMaps()+"/"+s.Name, "", nil, &m)
	if errors.Is(err, ErrNotFound) {
		s.version = ""
		return map[string]string{}, nil
	}
	if err != nil {
		return nil, err
	}
	s.version = m.Metadata.ResourceVersion
	if m.Data == nil {
		return map[string]string{}, nil
	}
	return m.Data, nil
}

func (s *State) Save(ctx context.Context, data map[string]string) error {
	m := ConfigMap{APIVersion: "v1", Kind: "ConfigMap", Data: data,
		Metadata: Meta{Name: s.Name, Namespace: s.Namespace, ResourceVersion: s.version}}
	method, path := http.MethodPut, s.configMaps()+"/"+s.Name
	if s.version == "" {
		method, path = http.MethodPost, s.configMaps()
	}
	var saved ConfigMap
	if err := s.Client.Do(ctx, method, path, "", m, &saved); err != nil {
		return err
	}
	s.version = saved.Metadata.ResourceVersion
	return nil
}
