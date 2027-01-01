package req

import (
	"context"
	"fmt"
	"io"
	"log/slog"
	"maps"
	"net/http"
	"slices"
	"sort"
	"strconv"
	"testing"
	"time"

	"github.com/ysocialoss/platform/deploy/staging-broker/internal/youtrack"
	"github.com/ysocialoss/platform/deploy/staging-broker/internal/ysocial"
)

const base = "https://ysocial.example"

var start = time.Date(2026, 12, 1, 12, 0, 0, 0, time.UTC)

func id(n int) string { return fmt.Sprintf("00000000-0000-4000-8000-%012d", n) }

func post(n int, content string) ysocial.Post {
	return ysocial.Post{ID: id(n), Content: content, CreatedAt: start.Add(time.Duration(n) * time.Minute), Author: ysocial.Author{ID: "u1", Handle: "ada"}}
}

type source struct {
	posts  []ysocial.Post
	hidden map[string]bool
	pages  int
	fail   int
	down   bool
}

func (s *source) Topic(_ context.Context, _, cursor string) (ysocial.Page, error) {
	s.pages++
	if s.fail != 0 && s.pages >= s.fail {
		return ysocial.Page{}, fmt.Errorf("bad page")
	}
	sorted := slices.Clone(s.posts)
	sort.Slice(sorted, func(i, j int) bool { return sorted[i].CreatedAt.After(sorted[j].CreatedAt) })
	sorted = slices.DeleteFunc(sorted, func(p ysocial.Post) bool { return s.hidden[p.ID] })
	from, _ := strconv.Atoi(cursor)
	to := min(from+2, len(sorted))
	page := ysocial.Page{Posts: sorted[from:to]}
	if to < len(sorted) {
		page.Next = strconv.Itoa(to)
	}
	return page, nil
}

func (s *source) Existing(_ context.Context, ids []string) (map[string]bool, error) {
	if s.down {
		return nil, fmt.Errorf("down")
	}
	found := map[string]bool{}
	for _, p := range s.posts {
		if slices.Contains(ids, p.ID) {
			found[p.ID] = true
		}
	}
	return found, nil
}

func (s *source) delete(ids ...string) {
	s.posts = slices.DeleteFunc(s.posts, func(p ysocial.Post) bool { return slices.Contains(ids, p.ID) })
}

type tracker struct {
	items     map[string]*youtrack.Issue
	order     []string
	created   int
	deleted   []string
	drafts    []youtrack.Draft
	createErr func(name string, n int) error
	listErr   error
}

func (t *tracker) ProjectID(context.Context, string) (string, error) { return "p1", nil }

func (t *tracker) Issues(context.Context, string) ([]youtrack.Issue, error) {
	if t.listErr != nil {
		return nil, t.listErr
	}
	var out []youtrack.Issue
	for _, key := range t.order {
		if item, ok := t.items[key]; ok {
			out = append(out, *item)
		}
	}
	return out, nil
}

func (t *tracker) Issue(_ context.Context, id string) (youtrack.Issue, error) {
	if item, ok := t.items[id]; ok {
		return *item, nil
	}
	return youtrack.Issue{}, youtrack.ErrNotFound
}

func (t *tracker) Create(_ context.Context, draft youtrack.Draft) (string, error) {
	if t.createErr != nil {
		if err := t.createErr(draft.Summary, t.created); err != nil {
			return "", err
		}
	}
	t.created++
	key := "item" + strconv.Itoa(t.created)
	if t.items == nil {
		t.items = map[string]*youtrack.Issue{}
	}
	t.items[key] = &youtrack.Issue{ID: key, Summary: draft.Summary, Description: draft.Description, CustomFields: draft.Fields}
	t.order = append(t.order, key)
	t.drafts = append(t.drafts, draft)
	return key, nil
}

func (t *tracker) Delete(_ context.Context, id string) error {
	if _, ok := t.items[id]; !ok {
		return youtrack.ErrNotFound
	}
	delete(t.items, id)
	t.deleted = append(t.deleted, id)
	return nil
}

func (t *tracker) Update(_ context.Context, id, summary, description string) error {
	item, ok := t.items[id]
	if !ok {
		return youtrack.ErrNotFound
	}
	if summary != "" {
		item.Summary = summary
	}
	item.Description = description
	return nil
}

func (t *tracker) move(id, state string) {
	t.items[id].CustomFields = []youtrack.Field{youtrack.Choice("Stage", "StateIssueCustomField", state)}
}

func (t *tracker) names() []string {
	var out []string
	for _, key := range t.order {
		if item, ok := t.items[key]; ok {
			out = append(out, item.Summary)
		}
	}
	return out
}

type store struct{ data map[string]string }

func (s *store) Load(context.Context) (map[string]string, error) { return maps.Clone(s.data), nil }

func (s *store) Save(_ context.Context, data map[string]string) error {
	s.data = maps.Clone(data)
	return nil
}

type world struct {
	source  *source
	tracker *tracker
	store   *store
	sync    *Sync
	now     time.Time
}

func newWorld(posts ...ysocial.Post) *world {
	w := &world{source: &source{posts: posts}, tracker: &tracker{}, store: &store{data: map[string]string{metaKey: fmt.Sprintf(`{"since":%d,"adopted":true}`, start.Unix())}}, now: start.Add(24 * time.Hour)}
	w.restart()
	return w
}

func (w *world) restart() {
	w.sync = &Sync{
		Config: Config{Topic: "req", Project: "YS", Intake: "Intake", Fields: []youtrack.Field{youtrack.Choice("Stage", "StateIssueCustomField", "Intake")}, PublicURL: base, AuthorLimit: 10, DeleteLimit: 3,
			Settle: 15 * time.Minute, Interval: time.Minute, FullEvery: time.Hour, Confirm: 30 * time.Minute},
		Source: w.source, Tracker: w.tracker, Store: w.store,
		Log: slog.New(slog.NewTextHandler(io.Discard, nil)),
		Now: func() time.Time { return w.now },
	}
}

func (w *world) once(t *testing.T) {
	t.Helper()
	if err := w.sync.Once(t.Context()); err != nil {
		t.Fatal(err)
	}
}

func (w *world) later(t *testing.T) {
	t.Helper()
	w.now = w.now.Add(time.Hour)
	w.once(t)
}

var badRequest = youtrack.StatusError{Code: http.StatusBadRequest}
