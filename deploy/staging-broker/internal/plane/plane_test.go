package plane

import (
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
)

func TestDoorbell(t *testing.T) {
	rings := 0
	d := &Doorbell{Secret: []byte("plane_wh_test"), Ring: func() { rings++ }}
	body := `{"event":"workitem.updated","event_id":"e1"}`
	send := func(signature string) int {
		req := httptest.NewRequest(http.MethodPost, "/plane", strings.NewReader(body))
		req.Header.Set("X-Plane-Signature", signature)
		rec := httptest.NewRecorder()
		d.ServeHTTP(rec, req)
		return rec.Code
	}
	if code := send(Sign([]byte("wrong"), []byte(body))); code != http.StatusUnauthorized {
		t.Fatalf("forged signature answered %d", code)
	}
	if code := send(Sign(d.Secret, []byte(body))); code != http.StatusAccepted || rings != 1 {
		t.Fatalf("valid delivery answered %d with %d rings", code, rings)
	}
	if code := send(Sign(d.Secret, []byte(body))); code != http.StatusAccepted || rings != 1 {
		t.Fatalf("repeated event rang again")
	}
}

func TestItemAndComments(t *testing.T) {
	var posted, patched int
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Header.Get("X-Api-Key") != "k" {
			w.WriteHeader(http.StatusUnauthorized)
			return
		}
		switch {
		case r.URL.Path == "/api/v1/workspaces/ys/work-items/YS-12/":
			w.Write([]byte(`{"id":"i1","project_id":"p1","state":{"name":"Testing","group":"started"},"labels":[{"name":"keep-staging"}]}`))
		case r.URL.Path == "/api/v1/workspaces/ys/projects/p1/work-items/i1/comments/" && r.Method == http.MethodGet:
			w.Write([]byte(`{"results":[{"id":"c1","external_id":"staging:a-1b2c"}]}`))
		case r.URL.Path == "/api/v1/workspaces/ys/projects/p1/work-items/i1/comments/" && r.Method == http.MethodPost:
			posted++
		case r.URL.Path == "/api/v1/workspaces/ys/projects/p1/work-items/i1/comments/c1/" && r.Method == http.MethodPatch:
			patched++
		default:
			w.WriteHeader(http.StatusNotFound)
		}
	}))
	defer server.Close()
	c := &Client{Base: server.URL, Workspace: "ys", Key: "k", HTTP: server.Client()}
	item, err := c.Item(t.Context(), "YS-12")
	if err != nil || item.State.Name != "Testing" || item.Labels[0].Name != "keep-staging" {
		t.Fatalf("got %+v, %v", item, err)
	}
	if err := c.UpsertComment(t.Context(), item, "staging:a-1b2c", "<p>x</p>"); err != nil || patched != 1 {
		t.Fatalf("did not edit in place: %v", err)
	}
	if err := c.UpsertComment(t.Context(), item, "staging:other-9f9f", "<p>x</p>"); err != nil || posted != 1 {
		t.Fatalf("did not create: %v", err)
	}
	if _, err := c.Item(t.Context(), "YS-404"); err != ErrNotFound {
		t.Fatalf("missing item: %v", err)
	}
}
