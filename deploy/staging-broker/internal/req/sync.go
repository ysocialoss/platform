package req

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"log/slog"
	"net/http"
	"sort"
	"time"

	"github.com/ysocialoss/platform/deploy/staging-broker/internal/youtrack"
	"github.com/ysocialoss/platform/deploy/staging-broker/internal/ysocial"
)

const (
	imported = "imported"
	linked   = "linked"
	skipped  = "skipped"
	capped   = "capped"
	deleted  = "deleted"

	metaKey = "_meta"

	maxTopicPages = 500
	authorWindow  = 24 * time.Hour
)

type Source interface {
	Topic(ctx context.Context, topic, cursor string) (ysocial.Page, error)
	Existing(ctx context.Context, ids []string) (map[string]bool, error)
}

type Tracker interface {
	ProjectID(ctx context.Context, shortName string) (string, error)
	Issues(ctx context.Context, query string) ([]youtrack.Issue, error)
	Issue(ctx context.Context, id string) (youtrack.Issue, error)
	Create(ctx context.Context, draft youtrack.Draft) (string, error)
	Update(ctx context.Context, id, summary, description string) error
	Delete(ctx context.Context, id string) error
}

type Store interface {
	Load(ctx context.Context) (map[string]string, error)
	Save(ctx context.Context, data map[string]string) error
}

type Config struct {
	Topic       string
	Project     string
	Intake      string
	Fields      []youtrack.Field
	PublicURL   string
	AuthorLimit int
	DeleteLimit int
	Settle      time.Duration
	Interval    time.Duration
	FullEvery   time.Duration
	Confirm     time.Duration
	Pace        time.Duration
}

type Sync struct {
	Config  Config
	Source  Source
	Tracker Tracker
	Store   Store
	Log     *slog.Logger
	Now     func() time.Time

	lastFull time.Time
}

type entry struct {
	Outcome       string `json:"o"`
	Author        string `json:"a,omitempty"`
	Posted        int64  `json:"t,omitempty"`
	Item          string `json:"i,omitempty"`
	Parent        string `json:"p,omitempty"`
	Missing       int64  `json:"m,omitempty"`
	ParentMissing int64  `json:"pm,omitempty"`
}

type meta struct {
	Since   int64 `json:"since"`
	Adopted bool  `json:"adopted,omitempty"`
}

type run struct {
	*Sync
	meta    meta
	entries map[string]entry
	project string
}

func (s *Sync) now() time.Time {
	if s.Now == nil {
		return time.Now()
	}
	return s.Now()
}

func (s *Sync) Run(ctx context.Context) {
	ticker := time.NewTicker(s.Config.Interval)
	defer ticker.Stop()
	for {
		limited, cancel := context.WithTimeout(ctx, 30*time.Minute)
		err := s.Once(limited)
		cancel()
		if err != nil && ctx.Err() == nil {
			s.Log.Error("loop failed", "loop", "requests", "error", err)
		}
		select {
		case <-ctx.Done():
			return
		case <-ticker.C:
		}
	}
}

func (s *Sync) Once(ctx context.Context) error {
	r := &run{Sync: s, entries: map[string]entry{}}
	data, err := s.Store.Load(ctx)
	if err != nil {
		return fmt.Errorf("load state: %w", err)
	}
	if raw, ok := data[metaKey]; ok {
		if err := json.Unmarshal([]byte(raw), &r.meta); err != nil {
			return fmt.Errorf("state entry %s: %w", metaKey, err)
		}
	}
	if r.meta.Since != 0 {
		for id, raw := range data {
			if id == metaKey {
				continue
			}
			var e entry
			if err := json.Unmarshal([]byte(raw), &e); err != nil {
				return fmt.Errorf("state entry %s: %w", id, err)
			}
			r.entries[id] = e
		}
	} else {
		r.meta = meta{Since: s.now().Unix()}
		if err := r.save(ctx); err != nil {
			return err
		}
		s.Log.Info("request import starts now, older posts are left out")
	}
	if !r.meta.Adopted {
		if err := r.adopt(ctx); err != nil {
			return err
		}
	}
	full := s.lastFull.IsZero() || s.now().Sub(s.lastFull) >= s.Config.FullEvery
	posts, err := r.scrape(ctx, full)
	if err != nil {
		return err
	}
	failure := r.add(ctx, posts)
	if full {
		failure = errors.Join(failure, r.removals(ctx))
	}
	if full && failure == nil {
		s.lastFull = s.now()
	}
	return failure
}

func (r *run) adopt(ctx context.Context) error {
	items, err := r.items(ctx)
	if err != nil {
		return err
	}
	patterns := linkPatterns(r.Config.PublicURL)
	for _, item := range items {
		if footers := patterns.footer.FindAllStringSubmatch(item.Description, -1); len(footers) > 0 {
			r.entries[footers[len(footers)-1][1]] = entry{Outcome: imported, Item: item.ID}
		}
	}
	r.meta.Adopted = true
	return r.save(ctx)
}

func (r *run) before(post ysocial.Post) bool {
	return post.CreatedAt.Unix() < r.meta.Since
}

func (r *run) scrape(ctx context.Context, full bool) ([]ysocial.Post, error) {
	var posts []ysocial.Post
	seen := map[string]bool{}
	cursors := map[string]bool{}
	cursor := ""
	for range maxTopicPages {
		page, err := r.Source.Topic(ctx, r.Config.Topic, cursor)
		if err != nil {
			return nil, err
		}
		known, old := len(page.Posts) > 0, len(page.Posts) > 0
		for _, post := range page.Posts {
			if _, ok := r.entries[post.ID]; !ok && !r.before(post) {
				known = false
			}
			old = old && r.before(post)
			if !seen[post.ID] {
				seen[post.ID] = true
				posts = append(posts, post)
			}
		}
		if page.Next == "" || old || (!full && known) {
			return posts, nil
		}
		if cursors[page.Next] {
			return nil, errors.New("ysocial pagination repeated a cursor")
		}
		cursors[page.Next] = true
		cursor = page.Next
	}
	return nil, errors.New("ysocial listing has too many pages")
}

func (r *run) save(ctx context.Context) error {
	data := make(map[string]string, len(r.entries)+1)
	head, err := json.Marshal(r.meta)
	if err != nil {
		return err
	}
	data[metaKey] = string(head)
	for id, e := range r.entries {
		raw, err := json.Marshal(e)
		if err != nil {
			return err
		}
		data[id] = string(raw)
	}
	limited, cancel := context.WithTimeout(context.WithoutCancel(ctx), 10*time.Second)
	defer cancel()
	if err := r.Store.Save(limited, data); err != nil {
		return fmt.Errorf("save state: %w", err)
	}
	return nil
}

func (r *run) pace(ctx context.Context) error {
	select {
	case <-ctx.Done():
		return ctx.Err()
	case <-time.After(r.Config.Pace):
		return nil
	}
}

func (r *run) resolve(ctx context.Context) error {
	if r.project != "" {
		return nil
	}
	if err := r.pace(ctx); err != nil {
		return err
	}
	project, err := r.Tracker.ProjectID(ctx, r.Config.Project)
	if err != nil {
		return err
	}
	r.project = project
	return nil
}

func (r *run) items(ctx context.Context) ([]youtrack.Issue, error) {
	if err := r.pace(ctx); err != nil {
		return nil, err
	}
	return r.Tracker.Issues(ctx, "project: "+r.Config.Project)
}

func (r *run) overLimit(post ysocial.Post) bool {
	if r.Config.AuthorLimit <= 0 {
		return false
	}
	at := post.CreatedAt.Unix()
	count := 0
	for _, e := range r.entries {
		if (e.Outcome == imported || e.Outcome == deleted) && e.Author == post.Author.ID && e.Posted <= at && e.Posted > at-int64(authorWindow.Seconds()) {
			count++
		}
	}
	return count >= r.Config.AuthorLimit
}

func record(outcome string, post ysocial.Post) entry {
	return entry{Outcome: outcome, Author: post.Author.ID, Posted: post.CreatedAt.Unix()}
}

func (r *run) forget() bool {
	changed := false
	for post, e := range r.entries {
		if e.Outcome != imported && e.Author != "" && r.now().Sub(time.Unix(e.Posted, 0)) > authorWindow {
			e.Author, e.Posted = "", 0
			r.entries[post] = e
			changed = true
		}
	}
	return changed
}

func (r *run) add(ctx context.Context, posts []ysocial.Post) error {
	var fresh []ysocial.Post
	changed := r.forget()
	for _, post := range posts {
		if _, ok := r.entries[post.ID]; ok || r.before(post) || r.now().Sub(post.CreatedAt) < r.Config.Settle {
			continue
		}
		if empty(post, r.Config.Topic) {
			r.entries[post.ID] = record(skipped, post)
			changed = true
			continue
		}
		fresh = append(fresh, post)
	}
	sort.Slice(fresh, func(i, j int) bool {
		if fresh[i].CreatedAt.Equal(fresh[j].CreatedAt) {
			return fresh[i].ID < fresh[j].ID
		}
		return fresh[i].CreatedAt.Before(fresh[j].CreatedAt)
	})

	if len(fresh) > 0 {
		if err := r.resolve(ctx); err != nil {
			return err
		}
		items, err := r.items(ctx)
		if err != nil {
			return err
		}
		fresh, changed = r.reconcile(fresh, items, changed)
	}
	if changed {
		if err := r.save(ctx); err != nil {
			return err
		}
	}

	var rejected []error
	created := 0
	defer func() {
		if created > 0 {
			r.Log.Info("requests imported", "count", created)
		}
	}()
	for _, post := range fresh {
		if r.overLimit(post) {
			r.Log.Warn("request over the author limit", "post", post.ID, "author", post.Author.Handle)
			r.entries[post.ID] = record(capped, post)
			if err := r.save(ctx); err != nil {
				return err
			}
			continue
		}
		name, body := render(post, r.Config.Topic, r.Config.PublicURL)
		if err := r.pace(ctx); err != nil {
			return err
		}
		item, err := r.Tracker.Create(ctx, youtrack.Draft{Project: r.project, Summary: name, Description: body, Fields: r.Config.Fields})
		var status youtrack.StatusError
		if errors.As(err, &status) && status.Code == http.StatusBadRequest {
			rejected = append(rejected, fmt.Errorf("post %s: %w", post.ID, err))
			continue
		}
		if err != nil {
			return errors.Join(append(rejected, fmt.Errorf("post %s: %w", post.ID, err))...)
		}
		e := record(imported, post)
		e.Item = item
		if other, _, ok := referenced(post); ok && quotedPattern.MatchString(body) {
			e.Parent = other.ID
		}
		r.entries[post.ID] = e
		created++
		if err := r.save(ctx); err != nil {
			return err
		}
	}
	return errors.Join(rejected...)
}

func (r *run) reconcile(fresh []ysocial.Post, items []youtrack.Issue, changed bool) ([]ysocial.Post, bool) {
	patterns := linkPatterns(r.Config.PublicURL)
	owned := map[string]string{}
	mentioned := map[string]bool{}
	for _, item := range items {
		for _, m := range patterns.any.FindAllStringSubmatch(item.Description, -1) {
			mentioned[m[1]] = true
		}
		if footers := patterns.footer.FindAllStringSubmatch(item.Description, -1); len(footers) > 0 {
			owned[footers[len(footers)-1][1]] = item.ID
		}
	}
	var rest []ysocial.Post
	for _, post := range fresh {
		switch {
		case owned[post.ID] != "":
			e := record(imported, post)
			e.Item = owned[post.ID]
			if other, _, ok := referenced(post); ok {
				e.Parent = other.ID
			}
			r.entries[post.ID] = e
			changed = true
		case mentioned[post.ID]:
			r.entries[post.ID] = record(linked, post)
			changed = true
		default:
			rest = append(rest, post)
		}
	}
	return rest, changed
}
