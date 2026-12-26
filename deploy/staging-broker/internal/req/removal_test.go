package req

import (
	"slices"
	"strings"
	"testing"
	"time"

	"github.com/ysocialoss/platform/deploy/staging-broker/internal/ysocial"
)

func TestLinkedPostIsNotImportedOrRemoved(t *testing.T) {
	w := newWorld(post(1, "#req one"))
	if _, err := w.tracker.CreateIntakeItem(t.Context(), "p1", "by hand", `<p>see <a href="`+base+`/posts/`+id(1)+`">this</a></p>`); err != nil {
		t.Fatal(err)
	}
	w.once(t)
	w.source.delete(id(1))
	w.later(t)
	w.later(t)
	if w.tracker.created != 1 || len(w.tracker.deleted) != 0 {
		t.Fatalf("created %d, deleted %v", w.tracker.created, w.tracker.deleted)
	}
}

func TestDeletedPostRemovesPendingItem(t *testing.T) {
	w := newWorld(post(1, "#req one"), post(2, "#req two"))
	w.once(t)
	w.source.delete(id(1))
	w.later(t)
	if len(w.tracker.deleted) != 0 {
		t.Fatal("removed after a single check")
	}
	w.later(t)
	if !slices.Equal(w.tracker.deleted, []string{"item1"}) {
		t.Fatalf("deleted %v", w.tracker.deleted)
	}
	w.source.posts = append(w.source.posts, post(1, "#req one"))
	w.later(t)
	if w.tracker.created != 2 {
		t.Fatal("a removed request came back")
	}
}

func TestDeletedPostRedactsAcceptedItem(t *testing.T) {
	w := newWorld(post(1, "#req secret"))
	w.once(t)
	w.tracker.items["item1"].Status = 1
	w.source.delete(id(1))
	w.later(t)
	w.later(t)
	item := w.tracker.items["item1"]
	if item == nil || item.Detail.Name != removedName || strings.Contains(item.Detail.Description, "secret") || strings.Contains(item.Detail.Description, "ada") {
		t.Fatalf("item %+v", item)
	}
}

func TestReappearingPostResetsTheCheck(t *testing.T) {
	w := newWorld(post(1, "#req one"))
	w.once(t)
	kept := w.source.posts
	w.source.posts = nil
	w.later(t)
	w.source.posts = kept
	w.later(t)
	w.source.posts = nil
	w.later(t)
	if len(w.tracker.deleted) != 0 {
		t.Fatalf("deleted %v", w.tracker.deleted)
	}
}

func TestMassDisappearanceRemovesNothing(t *testing.T) {
	w := newWorld(post(1, "#req a"), post(2, "#req b"), post(3, "#req c"), post(4, "#req d"))
	w.once(t)
	w.source.posts = nil
	for range 3 {
		w.now = w.now.Add(time.Hour)
		if err := w.sync.Once(t.Context()); err == nil {
			t.Fatal("expected the brake")
		}
	}
	if len(w.tracker.deleted) != 0 {
		t.Fatalf("deleted %v", w.tracker.deleted)
	}
}

func TestFailedStateCheckRemovesNothing(t *testing.T) {
	w := newWorld(post(1, "#req one"))
	w.once(t)
	w.source.delete(id(1))
	w.later(t)
	w.source.down = true
	w.now = w.now.Add(time.Hour)
	if err := w.sync.Once(t.Context()); err == nil || len(w.tracker.deleted) != 0 {
		t.Fatalf("deleted %v, %v", w.tracker.deleted, err)
	}
}

func TestDeletedParentRemovesOnlyTheQuote(t *testing.T) {
	parent := post(1, "the original words")
	reply := post(2, "#req please")
	reply.ParentID = parent.ID
	reply.Ancestors = []ysocial.Post{parent}
	w := newWorld(parent, reply)
	w.source.hidden = map[string]bool{parent.ID: true}
	w.once(t)
	if !strings.Contains(w.tracker.items["item1"].Detail.Description, "the original words") {
		t.Fatal("parent not quoted")
	}
	w.source.delete(parent.ID)
	w.later(t)
	w.later(t)
	got := w.tracker.items["item1"].Detail.Description
	if strings.Contains(got, "original") || strings.Contains(got, "In reply to") || !strings.Contains(got, "please") {
		t.Fatalf("description %s", got)
	}
}

func TestQuotedPostIsIncludedAndRemoved(t *testing.T) {
	quoted := post(1, "please add spoilers")
	quoted.Images = []ysocial.Image{{ID: id(9)}}
	quoting := post(2, "#req")
	quoting.Quote = &ysocial.Quote{Post: &quoted}
	w := newWorld(quoted, quoting)
	w.source.hidden = map[string]bool{quoted.ID: true}
	w.once(t)
	got := w.tracker.items["item1"].Detail.Description
	if !strings.Contains(got, "Quoting @ada") || !strings.Contains(got, "please add spoilers") || !strings.Contains(got, id(9)) {
		t.Fatalf("description %s", got)
	}
	w.source.delete(quoted.ID)
	w.later(t)
	w.later(t)
	got = w.tracker.items["item1"].Detail.Description
	if strings.Contains(got, "spoilers") || strings.Contains(got, id(9)) || !strings.Contains(got, "Post link") {
		t.Fatalf("description %s", got)
	}
}
