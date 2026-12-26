package ysocial

import (
	"fmt"
	"io"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
)

const (
	postID  = "11111111-1111-4111-8111-111111111111"
	otherID = "22222222-2222-4222-8222-222222222222"
)

func client(t *testing.T, handler http.HandlerFunc) *Client {
	server := httptest.NewServer(handler)
	t.Cleanup(server.Close)
	return &Client{Base: server.URL, HTTP: server.Client()}
}

func TestTopic(t *testing.T) {
	c := client(t, func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path != "/api/posts" || r.URL.Query().Get("topic") != "req" || r.URL.Query().Get("cursor") != "c1" {
			w.WriteHeader(http.StatusBadRequest)
			return
		}
		fmt.Fprintf(w, `{"posts":[{"id":%q,"parentId":null,"content":"#req x","createdAt":"2026-12-01T10:00:00.000Z","author":{"id":"u","handle":"h"},"gif":null}],"nextCursor":"c2"}`, postID)
	})
	page, err := c.Topic(t.Context(), "req", "c1")
	if err != nil || page.Next != "c2" || len(page.Posts) != 1 || page.Posts[0].ParentID != "" {
		t.Fatalf("page %+v, %v", page, err)
	}
}

func TestTopicRejectsBadResponses(t *testing.T) {
	for name, body := range map[string]string{
		"html":      `<html>challenge</html>`,
		"no posts":  `{"error":"x"}`,
		"bad id":    `{"posts":[{"id":"../x","createdAt":"2026-12-01T10:00:00Z","author":{"id":"u","handle":"h"}}]}`,
		"no author": fmt.Sprintf(`{"posts":[{"id":%q,"createdAt":"2026-12-01T10:00:00Z"}]}`, postID),
	} {
		c := client(t, func(w http.ResponseWriter, _ *http.Request) { io.WriteString(w, body) })
		if _, err := c.Topic(t.Context(), "req", ""); err == nil {
			t.Errorf("%s: expected an error", name)
		}
	}
}

func TestTopicReadsQuotes(t *testing.T) {
	c := client(t, func(w http.ResponseWriter, _ *http.Request) {
		fmt.Fprintf(w, `{"posts":[{"id":%q,"createdAt":"2026-12-01T10:00:00Z","author":{"id":"u","handle":"h"},"quote":{"state":"available","post":{"id":%q,"content":"q","author":{"id":"v","handle":"i"}}}},{"id":%q,"createdAt":"2026-12-01T10:00:00Z","author":{"id":"u","handle":"h"},"quote":{"state":"unavailable"}}]}`, postID, otherID, otherID)
	})
	page, err := c.Topic(t.Context(), "req", "")
	if err != nil || page.Posts[0].Quote.Post.Content != "q" || page.Posts[1].Quote.Post != nil {
		t.Fatalf("page %+v, %v", page, err)
	}
}

func TestExisting(t *testing.T) {
	calls := 0
	c := client(t, func(w http.ResponseWriter, r *http.Request) {
		calls++
		if n := len(strings.Split(r.URL.Query().Get("ids"), ",")); n > StateBatch {
			w.WriteHeader(http.StatusBadRequest)
			return
		}
		fmt.Fprintf(w, `{"posts":[{"id":%q}],"hiddenIds":[%q]}`, postID, otherID)
	})
	ids := make([]string, StateBatch+1)
	for i := range ids {
		ids[i] = postID
	}
	found, err := c.Existing(t.Context(), ids)
	if err != nil || calls != 2 || !found[postID] || !found[otherID] {
		t.Fatalf("found %v, calls %d, %v", found, calls, err)
	}
}

func TestExistingNeedsBothLists(t *testing.T) {
	c := client(t, func(w http.ResponseWriter, _ *http.Request) { io.WriteString(w, `{"posts":[]}`) })
	if _, err := c.Existing(t.Context(), []string{postID}); err == nil {
		t.Fatal("expected an error")
	}
}
