package plane

import (
	"bytes"
	"context"
	"crypto/hmac"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"strconv"
	"strings"
	"sync"
	"time"
)

var ErrNotFound = errors.New("work item not found")

type StatusError struct {
	Method string
	Path   string
	Code   int
}

func (e StatusError) Error() string {
	return fmt.Sprintf("%s %s returned %d", e.Method, e.Path, e.Code)
}

type Client struct {
	Base      string
	Workspace string
	Key       string
	HTTP      *http.Client
}

type State struct {
	Name  string `json:"name"`
	Group string `json:"group"`
}

type Label struct {
	Name string `json:"name"`
}

type Item struct {
	ID         string  `json:"id"`
	ProjectID  string  `json:"project_id"`
	Identifier string  `json:"identifier"`
	State      State   `json:"state"`
	Labels     []Label `json:"labels"`
}

type comment struct {
	ID         string `json:"id"`
	ExternalID string `json:"external_id"`
}

func (c *Client) call(ctx context.Context, method, path string, in, out any) error {
	var body io.Reader
	if in != nil {
		data, err := json.Marshal(in)
		if err != nil {
			return err
		}
		body = bytes.NewReader(data)
	}
	req, err := http.NewRequestWithContext(ctx, method, c.Base+path, body)
	if err != nil {
		return err
	}
	req.Header.Set("X-Api-Key", c.Key)
	req.Header.Set("Accept", "application/json")
	if in != nil {
		req.Header.Set("Content-Type", "application/json")
	}
	res, err := c.HTTP.Do(req)
	if err != nil {
		return err
	}
	defer res.Body.Close()
	if res.StatusCode == http.StatusNotFound {
		return ErrNotFound
	}
	if res.StatusCode == http.StatusTooManyRequests {
		wait, _ := strconv.Atoi(res.Header.Get("Retry-After"))
		return fmt.Errorf("plane rate limit reached, retry in %ds", wait)
	}
	if res.StatusCode >= 300 {
		return StatusError{Method: method, Path: path, Code: res.StatusCode}
	}
	if out == nil {
		return nil
	}
	return json.NewDecoder(io.LimitReader(res.Body, 16<<20)).Decode(out)
}

func (c *Client) ws() string {
	return "/api/v1/workspaces/" + url.PathEscape(c.Workspace)
}

func (c *Client) Item(ctx context.Context, key string) (Item, error) {
	var item Item
	err := c.call(ctx, http.MethodGet, c.ws()+"/work-items/"+url.PathEscape(key)+"/?expand=state,labels", nil, &item)
	return item, err
}

func (c *Client) commentsPath(item Item) string {
	return c.ws() + "/projects/" + url.PathEscape(item.ProjectID) + "/work-items/" + url.PathEscape(item.ID) + "/comments/"
}

func (c *Client) UpsertComment(ctx context.Context, item Item, externalID, html string) error {
	var page struct {
		Results []comment `json:"results"`
	}
	if err := c.call(ctx, http.MethodGet, c.commentsPath(item)+"?external_source=ysocial-staging&per_page=100&order_by=created_at", nil, &page); err != nil {
		return err
	}
	for _, existing := range page.Results {
		if existing.ExternalID == externalID {
			return c.call(ctx, http.MethodPatch, c.commentsPath(item)+url.PathEscape(existing.ID)+"/", map[string]string{"comment_html": html}, nil)
		}
	}
	return c.call(ctx, http.MethodPost, c.commentsPath(item), map[string]string{
		"comment_html":    html,
		"access":          "INTERNAL",
		"external_id":     externalID,
		"external_source": "ysocial-staging",
	}, nil)
}

type Doorbell struct {
	Secret []byte
	Ring   func()

	mu   sync.Mutex
	seen map[string]time.Time
	last time.Time
}

func Sign(secret, body []byte) string {
	mac := hmac.New(sha256.New, secret)
	mac.Write(body)
	return hex.EncodeToString(mac.Sum(nil))
}

func (d *Doorbell) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		w.WriteHeader(http.StatusMethodNotAllowed)
		return
	}
	body, err := io.ReadAll(io.LimitReader(r.Body, 1<<20))
	if err != nil {
		w.WriteHeader(http.StatusBadRequest)
		return
	}
	got, err := hex.DecodeString(strings.TrimSpace(r.Header.Get("X-Plane-Signature")))
	want, _ := hex.DecodeString(Sign(d.Secret, body))
	if err != nil || !hmac.Equal(got, want) {
		w.WriteHeader(http.StatusUnauthorized)
		return
	}
	var envelope struct {
		EventID string `json:"event_id"`
	}
	_ = json.Unmarshal(body, &envelope)
	now := time.Now()
	d.mu.Lock()
	if d.seen == nil {
		d.seen = map[string]time.Time{}
	}
	for id, at := range d.seen {
		if now.Sub(at) > time.Hour {
			delete(d.seen, id)
		}
	}
	duplicate := false
	if envelope.EventID != "" {
		_, duplicate = d.seen[envelope.EventID]
		d.seen[envelope.EventID] = now
	}
	ring := !duplicate && now.Sub(d.last) > 5*time.Second
	if ring {
		d.last = now
	}
	d.mu.Unlock()
	if ring {
		d.Ring()
	}
	w.WriteHeader(http.StatusAccepted)
}
