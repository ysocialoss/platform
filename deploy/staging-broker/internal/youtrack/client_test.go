package youtrack

import (
	"context"
	"errors"
	"io"
	"net/http"
	"net/http/httptest"
	"strconv"
	"strings"
	"testing"
)

func serve(t *testing.T, handler http.HandlerFunc) *Client {
	t.Helper()
	server := httptest.NewServer(handler)
	t.Cleanup(server.Close)
	return &Client{Base: server.URL + "/", Token: "secret", HTTP: server.Client()}
}

func TestCreateSendsFields(t *testing.T) {
	var got string
	c := serve(t, func(w http.ResponseWriter, r *http.Request) {
		if r.Method != http.MethodPost || r.URL.Path != "/api/issues" || r.Header.Get("Authorization") != "Bearer secret" {
			t.Errorf("%s %s %q", r.Method, r.URL.Path, r.Header.Get("Authorization"))
		}
		data, _ := io.ReadAll(r.Body)
		got = string(data)
		io.WriteString(w, `{"id":"2-7"}`)
	})
	id, err := c.Create(context.Background(), Draft{Project: "0-1", Summary: "s", Description: "d", Fields: []Field{Choice("Stage", "StateIssueCustomField", "Intake")}})
	if err != nil || id != "2-7" {
		t.Fatalf("%q %v", id, err)
	}
	for _, want := range []string{`"project":{"id":"0-1"}`, `"summary":"s"`, `{"name":"Stage","$type":"StateIssueCustomField","value":{"name":"Intake"}}`} {
		if !strings.Contains(got, want) {
			t.Errorf("%s not in %s", want, got)
		}
	}
}

func TestIssuesArePaged(t *testing.T) {
	c := serve(t, func(w http.ResponseWriter, r *http.Request) {
		skip, _ := strconv.Atoi(r.URL.Query().Get("$skip"))
		n := pageSize
		if skip > 0 {
			n = 1
		}
		items := make([]string, n)
		for i := range items {
			items[i] = `{"id":"` + strconv.Itoa(skip+i) + `"}`
		}
		io.WriteString(w, "["+strings.Join(items, ",")+"]")
	})
	issues, err := c.Issues(context.Background(), "project: YS")
	if err != nil || len(issues) != pageSize+1 {
		t.Fatalf("%d %v", len(issues), err)
	}
}

func TestStageTagsAndErrors(t *testing.T) {
	c := serve(t, func(w http.ResponseWriter, r *http.Request) {
		switch r.URL.Path {
		case "/api/issues/YS-1":
			io.WriteString(w, `{"id":"2-1","resolved":5,"tags":[{"name":"Keep-Staging"}],"customFields":[{"name":"Fix versions","value":[]},{"name":"Stage","value":{"name":"Done"}}]}`)
		case "/api/issues/YS-2":
			w.WriteHeader(http.StatusNotFound)
		default:
			w.WriteHeader(http.StatusBadRequest)
		}
	})
	issue, err := c.Issue(context.Background(), "YS-1")
	if err != nil || issue.Stage() != "Done" || !issue.Tagged("keep-staging") || issue.Resolved == nil {
		t.Fatalf("%+v %v", issue, err)
	}
	if _, err := c.Issue(context.Background(), "YS-2"); !errors.Is(err, ErrNotFound) {
		t.Fatal(err)
	}
	var status StatusError
	if err := c.Delete(context.Background(), "YS-3"); !errors.As(err, &status) || status.Code != http.StatusBadRequest {
		t.Fatal(err)
	}
}
