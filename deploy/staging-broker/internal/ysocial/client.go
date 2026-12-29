package ysocial

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"regexp"
	"strings"
	"time"
)

const (
	StateBatch = 50
	userAgent  = "ysocial-staging-broker"
	maxBody    = 8 << 20
)

var idPattern = regexp.MustCompile(`^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$`)

type Client struct {
	Base string
	HTTP *http.Client
}

type Author struct {
	ID     string `json:"id"`
	Handle string `json:"handle"`
}

type Image struct {
	ID string `json:"id"`
}

type Post struct {
	ID        string          `json:"id"`
	ParentID  string          `json:"parentId"`
	Content   string          `json:"content"`
	CreatedAt time.Time       `json:"createdAt"`
	Author    Author          `json:"author"`
	Images    []Image         `json:"images"`
	Gif       json.RawMessage `json:"gif"`
	Voice     json.RawMessage `json:"voice"`
	Poll      json.RawMessage `json:"poll"`
	Song      json.RawMessage `json:"song"`
	Quote     *Quote          `json:"quote"`
	Ancestors []Post          `json:"ancestors"`
}

type Quote struct {
	Post *Post `json:"post"`
}

type Page struct {
	Posts []Post
	Next  string
}

func (c *Client) get(ctx context.Context, path string, query url.Values, out any) error {
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, strings.TrimRight(c.Base, "/")+path+"?"+query.Encode(), nil)
	if err != nil {
		return err
	}
	req.Header.Set("Accept", "application/json")
	req.Header.Set("User-Agent", userAgent)
	res, err := c.HTTP.Do(req)
	if err != nil {
		return err
	}
	defer res.Body.Close()
	if res.StatusCode != http.StatusOK {
		return fmt.Errorf("ysocial %s returned %d", path, res.StatusCode)
	}
	if err := json.NewDecoder(io.LimitReader(res.Body, maxBody)).Decode(out); err != nil {
		return fmt.Errorf("ysocial %s: %w", path, err)
	}
	return nil
}

func (p Post) valid() bool {
	if !idPattern.MatchString(p.ID) || p.Author.ID == "" || p.Author.Handle == "" || p.CreatedAt.IsZero() {
		return false
	}
	if p.ParentID != "" && !idPattern.MatchString(p.ParentID) {
		return false
	}
	images := p.Images
	for _, other := range p.Ancestors {
		images = append(images[:len(images):len(images)], other.Images...)
	}
	if p.Quote != nil && p.Quote.Post != nil {
		if !idPattern.MatchString(p.Quote.Post.ID) || p.Quote.Post.Author.Handle == "" {
			return false
		}
		images = append(images[:len(images):len(images)], p.Quote.Post.Images...)
	}
	for _, image := range images {
		if !idPattern.MatchString(image.ID) {
			return false
		}
	}
	return true
}

func (c *Client) Topic(ctx context.Context, topic, cursor string) (Page, error) {
	query := url.Values{"topic": {topic}}
	if cursor != "" {
		query.Set("cursor", cursor)
	}
	var out struct {
		Posts *[]Post `json:"posts"`
		Next  string  `json:"nextCursor"`
	}
	if err := c.get(ctx, "/api/posts", query, &out); err != nil {
		return Page{}, err
	}
	if out.Posts == nil {
		return Page{}, errors.New("ysocial listing has no posts field")
	}
	for _, post := range *out.Posts {
		if !post.valid() {
			return Page{}, fmt.Errorf("ysocial listing has an unexpected post %q", post.ID)
		}
	}
	return Page{Posts: *out.Posts, Next: out.Next}, nil
}

func (c *Client) Existing(ctx context.Context, ids []string) (map[string]bool, error) {
	found := map[string]bool{}
	for start := 0; start < len(ids); start += StateBatch {
		batch := ids[start:min(start+StateBatch, len(ids))]
		var out struct {
			Posts *[]struct {
				ID string `json:"id"`
			} `json:"posts"`
			Hidden *[]string `json:"hiddenIds"`
		}
		if err := c.get(ctx, "/api/posts/states", url.Values{"ids": {strings.Join(batch, ",")}}, &out); err != nil {
			return nil, err
		}
		if out.Posts == nil || out.Hidden == nil {
			return nil, errors.New("ysocial post states are incomplete")
		}
		for _, post := range *out.Posts {
			found[post.ID] = true
		}
		for _, id := range *out.Hidden {
			found[id] = true
		}
	}
	return found, nil
}
