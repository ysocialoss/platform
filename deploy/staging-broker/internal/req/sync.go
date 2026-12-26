package req

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"log/slog"
	"net/http"
	"slices"
	"sort"
	"time"

	"github.com/ysocialoss/platform/deploy/staging-broker/internal/plane"
	"github.com/ysocialoss/platform/deploy/staging-broker/internal/ysocial"
)

const (
	imported = "imported"
	linked   = "linked"
	skipped  = "skipped"
	capped   = "capped"
	deleted  = "deleted"

	maxTopicPages = 500
	authorWindow  = 24 * time.Hour
)

type Source interface {
	Topic(ctx context.Context, topic, cursor string) (ysocial.Page, error)
	Existing(ctx context.Context, ids []string) (map[string]bool, error)
}

type Tracker interface {
	Project(ctx context.Context, identifier string) (plane.Project, error)
	IntakeItems(ctx context.Context, project string) ([]plane.IntakeItem, error)
	CreateIntakeItem(ctx context.Context, project, name, description string) (string, error)
	DeleteIntakeItem(ctx context.Context, project, issue string) error
	WorkItem(ctx context.Context, project, issue string) (plane.Detail, error)
	UpdateWorkItem(ctx context.Context, project, issue string, update plane.WorkItemUpdate) error
	EnsureLabel(ctx context.Context, project, name string) (string, error)
}

type Store interface {
	Load(ctx context.Context) (map[string]string, error)
	Save(ctx context.Context, data map[string]string) error
}

type Config struct {
	Topic       string
	Project     string
	Label       string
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
	Config Config
	Source Source
	Plane  Tracker
	Store  Store
	Log    *slog.Logger
	Now    func() time.Time

	lastFull time.Time
}

type entry struct {
	Outcome       string `json:"o"`
	Author        string `json:"a,omitempty"`
	Posted        int64  `json:"t,omitempty"`
	Item          string `json:"i,omitempty"`
	Parent        string `json:"p,omitempty"`
	Labelled      bool   `json:"l,omitempty"`
	Missing       int64  `json:"m,omitempty"`
	ParentMissing int64  `json:"pm,omitempty"`
}

type run struct {
	*Sync
	entries map[string]entry
	project string
	label   string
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
	for id, raw := range data {
		var e entry
		if err := json.Unmarshal([]byte(raw), &e); err != nil {
			return fmt.Errorf("state entry %s: %w", id, err)
		}
		r.entries[id] = e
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
		known := len(page.Posts) > 0
		for _, post := range page.Posts {
			if _, ok := r.entries[post.ID]; !ok {
				known = false
			}
			if !seen[post.ID] {
				seen[post.ID] = true
				posts = append(posts, post)
			}
		}
		if page.Next == "" || (!full && known) {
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
	data := make(map[string]string, len(r.entries))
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
	project, err := r.Plane.Project(ctx, r.Config.Project)
	if err != nil {
		return err
	}
	if !project.IntakeView {
		return fmt.Errorf("intake is not enabled for project %s", r.Config.Project)
	}
	r.project = project.ID
	return nil
}

func (r *run) items(ctx context.Context) ([]plane.IntakeItem, error) {
	if err := r.resolve(ctx); err != nil {
		return nil, err
	}
	if err := r.pace(ctx); err != nil {
		return nil, err
	}
	return r.Plane.IntakeItems(ctx, r.project)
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
		if _, ok := r.entries[post.ID]; ok || r.now().Sub(post.CreatedAt) < r.Config.Settle {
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

	unlabelled := false
	for _, e := range r.entries {
		unlabelled = unlabelled || (e.Outcome == imported && !e.Labelled)
	}
	if len(fresh) > 0 || unlabelled {
		items, err := r.items(ctx)
		if err != nil {
			return err
		}
		fresh, changed = r.reconcile(fresh, items, changed)
		if changed {
			if err := r.save(ctx); err != nil {
				return err
			}
			changed = false
		}
		if err := r.relabel(ctx, items); err != nil {
			return err
		}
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
		item, err := r.Plane.CreateIntakeItem(ctx, r.project, name, body)
		var status plane.StatusError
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
		if err := r.setLabel(ctx, post.ID, nil); err != nil {
			r.Log.Warn("request not labelled", "post", post.ID, "error", err)
		}
	}
	return errors.Join(rejected...)
}

func (r *run) reconcile(fresh []ysocial.Post, items []plane.IntakeItem, changed bool) ([]ysocial.Post, bool) {
	patterns := linkPatterns(r.Config.PublicURL)
	owned := map[string]string{}
	mentioned := map[string]bool{}
	for _, item := range items {
		for _, m := range patterns.any.FindAllStringSubmatch(item.Detail.Description, -1) {
			mentioned[m[1]] = true
		}
		if footers := patterns.footer.FindAllStringSubmatch(item.Detail.Description, -1); len(footers) > 0 {
			owned[footers[len(footers)-1][1]] = item.IssueID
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

func (r *run) setLabel(ctx context.Context, post string, current []string) error {
	e := r.entries[post]
	if r.label == "" {
		if err := r.pace(ctx); err != nil {
			return err
		}
		label, err := r.Plane.EnsureLabel(ctx, r.project, r.Config.Label)
		if err != nil {
			return err
		}
		r.label = label
	}
	if !slices.Contains(current, r.label) {
		if err := r.pace(ctx); err != nil {
			return err
		}
		if err := r.Plane.UpdateWorkItem(ctx, r.project, e.Item, plane.WorkItemUpdate{Labels: append(slices.Clone(current), r.label)}); err != nil {
			return err
		}
	}
	e.Labelled = true
	r.entries[post] = e
	return r.save(ctx)
}

func (r *run) relabel(ctx context.Context, items []plane.IntakeItem) error {
	byID := map[string]plane.IntakeItem{}
	for _, item := range items {
		byID[item.IssueID] = item
	}
	var posts []string
	for post, e := range r.entries {
		if e.Outcome == imported && !e.Labelled {
			posts = append(posts, post)
		}
	}
	sort.Strings(posts)
	for _, post := range posts {
		item, ok := byID[r.entries[post].Item]
		if !ok {
			e := r.entries[post]
			e.Labelled = true
			r.entries[post] = e
			if err := r.save(ctx); err != nil {
				return err
			}
			continue
		}
		if err := r.setLabel(ctx, post, item.Detail.Labels); err != nil {
			r.Log.Warn("request not labelled", "post", post, "error", err)
			return nil
		}
	}
	return nil
}
