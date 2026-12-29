package plane

import (
	"encoding/json"
	"errors"
	"io"
	"net/http"
	"net/http/httptest"
	"testing"
)

func client(t *testing.T, handler http.HandlerFunc) *Client {
	server := httptest.NewServer(handler)
	t.Cleanup(server.Close)
	return &Client{Base: server.URL, Workspace: "ys", Key: "k", HTTP: server.Client()}
}

func TestIntakeItemsFollowsPages(t *testing.T) {
	c := client(t, func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Query().Get("cursor") == "" {
			io.WriteString(w, `{"results":[{"issue":"a","status":-2,"issue_detail":{"labels":["l1"]}}],"next_cursor":"50:1:0","next_page_results":true}`)
			return
		}
		io.WriteString(w, `{"results":[{"issue":"b","status":1}],"next_cursor":"50:2:0","next_page_results":false}`)
	})
	items, err := c.IntakeItems(t.Context(), "p1")
	if err != nil || len(items) != 2 || items[0].Detail.Labels[0] != "l1" || items[1].Status != StatusAccepted {
		t.Fatalf("items %+v, %v", items, err)
	}
}

func TestListRejectsUnexpectedShape(t *testing.T) {
	c := client(t, func(w http.ResponseWriter, _ *http.Request) { io.WriteString(w, `{"data":[]}`) })
	if _, err := c.IntakeItems(t.Context(), "p1"); err == nil {
		t.Fatal("expected an error")
	}
}

func TestCreateIntakeItem(t *testing.T) {
	c := client(t, func(w http.ResponseWriter, r *http.Request) {
		var body struct {
			Issue map[string]string `json:"issue"`
		}
		json.NewDecoder(r.Body).Decode(&body)
		if r.Method != http.MethodPost || r.URL.Path != "/api/v1/workspaces/ys/projects/p1/intake-issues/" || body.Issue["name"] != "n" || body.Issue["description_html"] != "<p>d</p>" {
			w.WriteHeader(http.StatusBadRequest)
			return
		}
		w.WriteHeader(http.StatusCreated)
		io.WriteString(w, `{"issue":"i1"}`)
	})
	id, err := c.CreateIntakeItem(t.Context(), "p1", "n", "<p>d</p>")
	if err != nil || id != "i1" {
		t.Fatalf("id %q, %v", id, err)
	}
}

func TestEnsureLabel(t *testing.T) {
	created := 0
	c := client(t, func(w http.ResponseWriter, r *http.Request) {
		if r.Method == http.MethodPost {
			created++
			io.WriteString(w, `{"id":"new"}`)
			return
		}
		io.WriteString(w, `{"results":[{"id":"old","name":"user-request"}],"next_page_results":false}`)
	})
	if id, err := c.EnsureLabel(t.Context(), "p1", "User-Request"); err != nil || id != "old" || created != 0 {
		t.Fatalf("existing %q %v %d", id, err, created)
	}
	if id, err := c.EnsureLabel(t.Context(), "p1", "Other"); err != nil || id != "new" || created != 1 {
		t.Fatalf("new %q %v %d", id, err, created)
	}
}

func TestStatusError(t *testing.T) {
	c := client(t, func(w http.ResponseWriter, _ *http.Request) { w.WriteHeader(http.StatusForbidden) })
	err := c.DeleteIntakeItem(t.Context(), "p1", "i1")
	var status StatusError
	if !errors.As(err, &status) || status.Code != http.StatusForbidden {
		t.Fatalf("error %v", err)
	}
}
