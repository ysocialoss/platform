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

func TestBackfillThenOnlyNewPosts(t *testing.T) {
	w := newWorld(post(1, "#req one"), post(2, "#req two"), post(3, "#req three"), post(4, "#req"), post(5, "#req five"))
	w.once(t)
	if got := w.tracker.names(); !slices.Equal(got, []string{"one", "two", "three", "five"}) {
		t.Fatalf("items %v", got)
	}
	for _, item := range w.tracker.items {
		if !slices.Equal(item.Detail.Labels, []string{"lab"}) {
			t.Fatalf("labels %v", item.Detail.Labels)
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
			return fmt.Errorf("plane rate limit reached")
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

func TestLostStateIsRecoveredFromPlane(t *testing.T) {
	w := newWorld(post(1, "#req one"), post(2, "#req two"))
	w.once(t)
	w.store.data = nil
	w.restart()
	w.once(t)
	if w.tracker.created != 2 || len(w.store.data) != 2 {
		t.Fatalf("created %d, state %d", w.tracker.created, len(w.store.data))
	}
}

func TestBadPageRecordsNothing(t *testing.T) {
	w := newWorld(post(1, "#req one"), post(2, "#req two"), post(3, "#req three"))
	w.source.fail = 2
	if err := w.sync.Once(t.Context()); err == nil {
		t.Fatal("expected an error")
	}
	if w.tracker.created != 0 || len(w.store.data) != 0 {
		t.Fatalf("created %d, state %v", w.tracker.created, w.store.data)
	}
}

func TestIntakeDisabled(t *testing.T) {
	w := newWorld(post(1, "#req one"))
	w.tracker.intakeOff = true
	if err := w.sync.Once(t.Context()); err == nil || w.tracker.created != 0 {
		t.Fatalf("created %d, %v", w.tracker.created, err)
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

func TestLabelIsRetried(t *testing.T) {
	w := newWorld(post(1, "#req one"), post(2, "#req two"))
	w.tracker.labelErr = fmt.Errorf("forbidden")
	w.once(t)
	if w.tracker.created != 2 {
		t.Fatalf("labelling blocked imports: %d", w.tracker.created)
	}
	w.tracker.labelCalls = 0
	w.once(t)
	if w.tracker.labelCalls != 1 {
		t.Fatalf("retries stop at the first failure, got %d", w.tracker.labelCalls)
	}
	w.tracker.labelErr = nil
	w.tracker.items["item1"].Detail.Labels = []string{"bug"}
	w.once(t)
	if got := w.tracker.items["item1"].Detail.Labels; !slices.Equal(got, []string{"bug", "lab"}) {
		t.Fatalf("labels %v", got)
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
	if err := json.Unmarshal([]byte(w.store.data[id(1)]), &e); err != nil || e.Outcome != imported || e.Item != "item1" || !e.Labelled {
		t.Fatalf("entry %+v, %v", e, err)
	}
	if len(w.store.data[id(1)]) > 200 {
		t.Fatalf("entry too large: %s", w.store.data[id(1)])
	}
}
