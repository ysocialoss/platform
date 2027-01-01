package youtrack

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"strconv"
	"strings"
)

const (
	pageSize    = 100
	maxPages    = 500
	issueFields = "id,idReadable,summary,description,resolved,tags(name),customFields(name,value(name))"
	stageField  = "Stage"
)

var ErrNotFound = errors.New("youtrack: not found")

type StatusError struct {
	Method string
	Path   string
	Code   int
}

func (e StatusError) Error() string {
	return fmt.Sprintf("%s %s returned %d", e.Method, e.Path, e.Code)
}

type Client struct {
	Base  string
	Token string
	HTTP  *http.Client
}

type Value struct {
	Name string `json:"name"`
}

type Field struct {
	Name  string          `json:"name"`
	Type  string          `json:"$type,omitempty"`
	Value json.RawMessage `json:"value"`
}

type Tag struct {
	Name string `json:"name"`
}

type Issue struct {
	ID           string  `json:"id"`
	IDReadable   string  `json:"idReadable"`
	Summary      string  `json:"summary"`
	Description  string  `json:"description"`
	Resolved     *int64  `json:"resolved"`
	Tags         []Tag   `json:"tags"`
	CustomFields []Field `json:"customFields"`
}

type Comment struct {
	ID      string `json:"id"`
	Text    string `json:"text"`
	Deleted bool   `json:"deleted"`
}

type Draft struct {
	Project     string
	Summary     string
	Description string
	Fields      []Field
}

func Choice(field, kind, value string) Field {
	raw, _ := json.Marshal(Value{Name: value})
	return Field{Name: field, Type: kind, Value: raw}
}

func (i Issue) Stage() string {
	for _, f := range i.CustomFields {
		if strings.EqualFold(f.Name, stageField) {
			var v Value
			if json.Unmarshal(f.Value, &v) == nil {
				return v.Name
			}
		}
	}
	return ""
}

func (i Issue) Tagged(name string) bool {
	for _, t := range i.Tags {
		if strings.EqualFold(t.Name, name) {
			return true
		}
	}
	return false
}

func (c *Client) call(ctx context.Context, method, path string, query url.Values, in, out any) error {
	var body io.Reader
	if in != nil {
		data, err := json.Marshal(in)
		if err != nil {
			return err
		}
		body = bytes.NewReader(data)
	}
	target := strings.TrimRight(c.Base, "/") + path
	if len(query) > 0 {
		target += "?" + query.Encode()
	}
	req, err := http.NewRequestWithContext(ctx, method, target, body)
	if err != nil {
		return err
	}
	req.Header.Set("Authorization", "Bearer "+c.Token)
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
		return fmt.Errorf("youtrack rate limit reached, retry in %ds", wait)
	}
	if res.StatusCode >= 300 {
		return StatusError{Method: method, Path: path, Code: res.StatusCode}
	}
	if out == nil {
		return nil
	}
	return json.NewDecoder(io.LimitReader(res.Body, 16<<20)).Decode(out)
}

func list[T any](ctx context.Context, c *Client, path string, query url.Values) ([]T, error) {
	var all []T
	for n := range maxPages {
		query.Set("$top", strconv.Itoa(pageSize))
		query.Set("$skip", strconv.Itoa(n*pageSize))
		var page []T
		if err := c.call(ctx, http.MethodGet, path, query, nil, &page); err != nil {
			return nil, err
		}
		all = append(all, page...)
		if len(page) < pageSize {
			return all, nil
		}
	}
	return nil, errors.New("youtrack list has too many pages")
}

func issuePath(id string) string { return "/api/issues/" + url.PathEscape(id) }

func (c *Client) ProjectID(ctx context.Context, shortName string) (string, error) {
	projects, err := list[struct {
		ID        string `json:"id"`
		ShortName string `json:"shortName"`
	}](ctx, c, "/api/admin/projects", url.Values{"fields": {"id,shortName"}})
	if err != nil {
		return "", err
	}
	for _, p := range projects {
		if strings.EqualFold(p.ShortName, shortName) {
			return p.ID, nil
		}
	}
	return "", errors.New("youtrack project " + shortName + " not found")
}

func (c *Client) Issues(ctx context.Context, query string) ([]Issue, error) {
	return list[Issue](ctx, c, "/api/issues", url.Values{"query": {query}, "fields": {issueFields}})
}

func (c *Client) Issue(ctx context.Context, id string) (Issue, error) {
	var out Issue
	err := c.call(ctx, http.MethodGet, issuePath(id), url.Values{"fields": {issueFields}}, nil, &out)
	return out, err
}

func (c *Client) Create(ctx context.Context, draft Draft) (string, error) {
	in := map[string]any{
		"project":      map[string]string{"id": draft.Project},
		"summary":      draft.Summary,
		"description":  draft.Description,
		"customFields": draft.Fields,
	}
	var out Issue
	if err := c.call(ctx, http.MethodPost, "/api/issues", url.Values{"fields": {"id"}}, in, &out); err != nil {
		return "", err
	}
	if out.ID == "" {
		return "", errors.New("youtrack created an issue without an id")
	}
	return out.ID, nil
}

func (c *Client) Update(ctx context.Context, id, summary, description string) error {
	in := map[string]string{"description": description}
	if summary != "" {
		in["summary"] = summary
	}
	return c.call(ctx, http.MethodPost, issuePath(id), nil, in, nil)
}

func (c *Client) Delete(ctx context.Context, id string) error {
	return c.call(ctx, http.MethodDelete, issuePath(id), nil, nil, nil)
}

func (c *Client) Comments(ctx context.Context, id string) ([]Comment, error) {
	return list[Comment](ctx, c, issuePath(id)+"/comments", url.Values{"fields": {"id,text,deleted"}})
}

func (c *Client) AddComment(ctx context.Context, id, text string) error {
	return c.call(ctx, http.MethodPost, issuePath(id)+"/comments", nil, map[string]string{"text": text}, nil)
}

func (c *Client) UpdateComment(ctx context.Context, id, comment, text string) error {
	return c.call(ctx, http.MethodPost, issuePath(id)+"/comments/"+url.PathEscape(comment), nil, map[string]string{"text": text}, nil)
}
