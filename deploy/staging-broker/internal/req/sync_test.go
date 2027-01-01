package req

import (
	"encoding/json"
	"fmt"
	"slices"
	"strings"
	"testing"
	"time"

	"github.com/ysocialoss/platform/deploy/staging-broker/internal/ysocial"
)

func TestImportsEachPostOnce(t *testing.T) {
	w := newWorld(post(1, "#req one"), post(2, "#req two"), post(3, "#req three"), post(4, "#req"), post(5, "#req five"))
	w.once(t)
	if got := w.tracker.names(); !slices.Equal(got, []string{"one", "two", "three", "five"}) {
		t.Fatalf("items %v", got)
	}
	for _, draft := range w.tracker.drafts {
		if draft.Project != "p1" || len(draft.Fields) != 1 {
			t.Fatalf("draft %+v", draft)
		}
	}
	w.restart()
	w.once(t)
	if w.tracker.created != 4 {
		t.Fatalf("restart created again: %d", w.tracker.created)
	}
	w.source.posts = append(w.source.posts, post(6, "#req six"))
	w.source.pages = 0
	w.once(t)
	if w.tracker.created != 5 || w.source.pages != 2 {
		t.Fatalf("created %d, pages %d", w.tracker.created, w.source.pages)
	}
}

func TestSettleDelay(t *testing.T) {
	w := newWorld(post(1, "#req one"))
	w.now = start.Add(10 * time.Minute)
	w.once(t)
	if w.tracker.created != 0 {
		t.Fatal("imported before the edit window closed")
	}
	w.later(t)
	if w.tracker.created != 1 {
		t.Fatal("not imported after the edit window")
	}
}

func TestFailureMidwayResumesWithoutDuplicates(t *testing.T) {
	w := newWorld(post(1, "#req one"), post(2, "#req two"), post(3, "#req three"))
	w.tracker.createErr = func(_ string, n int) error {
		if n == 1 {
			return fmt.Errorf("youtrack rate limit reached")
		}
		return nil
	}
	if err := w.sync.Once(t.Context()); err == nil {
		t.Fatal("expected the failure")
	}
	w.tracker.createErr = nil
	w.once(t)
	if got := w.tracker.names(); !slices.Equal(got, []string{"one", "two", "three"}) {
		t.Fatalf("items %v", got)
	}
}

func TestRejectedPostDoesNotBlockTheRest(t *testing.T) {
	w := newWorld(post(1, "#req one"), post(2, "#req bad"), post(3, "#req three"))
	w.tracker.createErr = func(name string, _ int) error {
		if name == "bad" {
			return badRequest
		}
		return nil
	}
	if err := w.sync.Once(t.Context()); err == nil {
		t.Fatal("expected the rejection to be reported")
	}
	if got := w.tracker.names(); !slices.Equal(got, []string{"one", "three"}) {
		t.Fatalf("items %v", got)
	}
}

func TestFirstRunLeavesExistingPostsAlone(t *testing.T) {
	w := newWorld(post(1, "#req one"), post(2, "#req two"), post(3, "#req three"), post(4, "#req four"), post(5, "#req five"))
	w.store.data = map[string]string{id(1): `{"o":"imported","i":"plane-item","l":true}`}
	w.once(t)
	if w.tracker.created != 0 || len(w.store.data) != 1 || w.source.pages != 1 {
		t.Fatalf("created %d, pages %d, state %v", w.tracker.created, w.source.pages, w.store.data)
	}
	late := post(6, "#req six")
	late.CreatedAt = w.now.Add(time.Minute)
	w.source.posts = append(w.source.posts, late)
	w.source.pages = 0
	w.now = w.now.Add(time.Hour)
	w.restart()
	w.once(t)
	if got := w.tracker.names(); !slices.Equal(got, []string{"six"}) || w.source.pages != 2 {
		t.Fatalf("items %v, pages %d", got, w.source.pages)
	}
}

func TestLostStateAdoptsExistingIssues(t *testing.T) {
	w := newWorld(post(1, "#req one"), post(2, "#req two"))
	w.once(t)
	w.store.data = nil
	w.restart()
	w.once(t)
	if w.tracker.created != 2 {
		t.Fatalf("created %d", w.tracker.created)
	}
	w.source.delete(id(1))
	w.later(t)
	w.later(t)
	if !slices.Equal(w.tracker.deleted, []string{"item1"}) {
		t.Fatalf("deleted %v", w.tracker.deleted)
	}
}

func TestFailedAdoptionKeepsTheStartTime(t *testing.T) {
	w := newWorld()
	w.store.data = nil
	w.tracker.listErr = fmt.Errorf("down")
	if err := w.sync.Once(t.Context()); err == nil {
		t.Fatal("expected the failure")
	}
	first := w.store.data[metaKey]
	w.tracker.listErr = nil
	w.later(t)
	if got := w.store.data[metaKey]; got != strings.Replace(first, "}", `,"adopted":true}`, 1) {
		t.Fatalf("meta %s, was %s", got, first)
	}
}

func TestBadPageRecordsNothing(t *testing.T) {
	w := newWorld(post(1, "#req one"), post(2, "#req two"), post(3, "#req three"))
	w.source.fail = 2
	if err := w.sync.Once(t.Context()); err == nil {
		t.Fatal("expected an error")
	}
	if w.tracker.created != 0 || len(w.store.data) != 1 {
		t.Fatalf("created %d, state %v", w.tracker.created, w.store.data)
	}
}

func TestAuthorLimit(t *testing.T) {
	var posts []ysocial.Post
	for n := range 12 {
		posts = append(posts, post(n+1, fmt.Sprintf("#req %d", n)))
	}
	late := post(20, "#req next day")
	late.CreatedAt = start.Add(48 * time.Hour)
	w := newWorld(append(posts, late)...)
	w.now = start.Add(72 * time.Hour)
	w.once(t)
	w.restart()
	w.once(t)
	if w.tracker.created != 11 {
		t.Fatalf("created %d", w.tracker.created)
	}
}

func TestAuthorIsForgottenForUntrackedPosts(t *testing.T) {
	w := newWorld(post(1, "#req one"), post(2, "#req"))
	w.once(t)
	w.later(t)
	w.now = w.now.Add(24 * time.Hour)
	w.once(t)
	if strings.Contains(w.store.data[id(2)], "u1") || !strings.Contains(w.store.data[id(1)], "u1") {
		t.Fatalf("state %v", w.store.data)
	}
}

func TestStateStaysSmall(t *testing.T) {
	w := newWorld(post(1, "#req one"))
	w.once(t)
	var e entry
	if err := json.Unmarshal([]byte(w.store.data[id(1)]), &e); err != nil || e.Outcome != imported || e.Item != "item1" {
		t.Fatalf("entry %+v, %v", e, err)
	}
	if len(w.store.data[id(1)]) > 200 {
		t.Fatalf("entry too large: %s", w.store.data[id(1)])
	}
}
