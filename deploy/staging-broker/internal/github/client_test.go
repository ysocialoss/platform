package github

import (
	"archive/zip"
	"bytes"
	"context"
	"crypto/rand"
	"crypto/rsa"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"
)

func zipped(t *testing.T, files map[string]string) []byte {
	var buf bytes.Buffer
	w := zip.NewWriter(&buf)
	for name, content := range files {
		f, err := w.Create(name)
		if err != nil {
			t.Fatal(err)
		}
		f.Write([]byte(content))
	}
	w.Close()
	return buf.Bytes()
}

func TestArtifactExtractsTheRequest(t *testing.T) {
	archive := zipped(t, map[string]string{"request.json": `{"version":1}`})
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Header.Get("Authorization") != "Bearer t0k" {
			w.WriteHeader(http.StatusUnauthorized)
			return
		}
		switch r.URL.Path {
		case "/repos/o/r/actions/runs/7/artifacts":
			w.Write([]byte(`{"artifacts":[{"id":9,"name":"staging-request","expired":false,"size_in_bytes":100}]}`))
		case "/repos/o/r/actions/artifacts/9/zip":
			w.Write(archive)
		default:
			w.WriteHeader(http.StatusNotFound)
		}
	}))
	defer server.Close()
	c := &Client{API: server.URL, Repo: "o/r", Auth: StaticToken("t0k"), HTTP: server.Client()}
	data, err := c.Artifact(context.Background(), 7, "staging-request", "request.json", 1<<16)
	if err != nil || string(data) != `{"version":1}` {
		t.Fatalf("got %q, %v", data, err)
	}
}

func TestExtractRejectsExtraFiles(t *testing.T) {
	archive := zipped(t, map[string]string{"request.json": "{}", "evil.sh": "x"})
	if _, err := extract(archive, "request.json", 1<<16); err == nil {
		t.Fatal("accepted an archive with two files")
	}
}

func TestUsesWorkflow(t *testing.T) {
	run := Run{ReferencedWorkflows: []ReferencedWorkflow{{Path: "o/r/.github/workflows/staging-build.yml@main", Ref: "refs/heads/main"}}}
	if !UsesWorkflow(run, "o/r", ".github/workflows/staging-build.yml", "refs/heads/main") {
		t.Fatal("did not match main")
	}
	run.ReferencedWorkflows[0].Ref = "refs/heads/feature"
	if UsesWorkflow(run, "o/r", ".github/workflows/staging-build.yml", "refs/heads/main") {
		t.Fatal("matched a branch ref")
	}
}

func TestAppTokenSignsAJWT(t *testing.T) {
	key, _ := rsa.GenerateKey(rand.Reader, 2048)
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path != "/app/installations/5/access_tokens" || !strings.HasPrefix(r.Header.Get("Authorization"), "Bearer ey") {
			w.WriteHeader(http.StatusUnauthorized)
			return
		}
		w.WriteHeader(http.StatusCreated)
		w.Write([]byte(`{"token":"inst","expires_at":"` + time.Now().Add(time.Hour).Format(time.RFC3339) + `"}`))
	}))
	defer server.Close()
	a := &AppToken{API: server.URL, AppID: 1, InstallationID: 5, Key: key, HTTP: server.Client()}
	token, err := a.Token(context.Background())
	if err != nil || token != "inst" {
		t.Fatalf("got %q, %v", token, err)
	}
}
