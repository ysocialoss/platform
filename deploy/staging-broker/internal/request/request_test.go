package request

import (
	"strings"
	"testing"
	"time"
)

const registry = "ghcr.io/ysocialoss"

var digest = strings.Repeat("a", 64)

func TestParseAcceptsADeploy(t *testing.T) {
	r, err := Parse([]byte(`{"version":1,"kind":"deploy","slug":"feat-x-1a2b","services":{"api":{"image":"ghcr.io/ysocialoss/api@sha256:`+digest+`"},"admin":{"image":"ghcr.io/ysocialoss/web-admin@sha256:`+digest+`"}},"data":"reseed","seedProfile":"bulk","ttl":"3d"}`), registry)
	if err != nil {
		t.Fatal(err)
	}
	if r.Lifetime() != 72*time.Hour || len(r.Services) != 2 {
		t.Fatalf("unexpected request %+v", r)
	}
}

func TestParseAcceptsATeardown(t *testing.T) {
	if _, err := Parse([]byte(`{"version":1,"kind":"teardown","slug":"feat-x-1a2b"}`), registry); err != nil {
		t.Fatal(err)
	}
}

func TestParseRejects(t *testing.T) {
	base := `"version":1,"kind":"deploy","slug":"feat-x-1a2b","data":"keep","seedProfile":"standard","ttl":"7d"`
	cases := map[string]string{
		"unknown field":   `{` + base + `,"branch":"main"}`,
		"tag reference":   `{` + base + `,"services":{"api":{"image":"ghcr.io/ysocialoss/api:latest"}}}`,
		"foreign image":   `{` + base + `,"services":{"api":{"image":"ghcr.io/evil/api@sha256:` + digest + `"}}}`,
		"swapped image":   `{` + base + `,"services":{"web":{"image":"ghcr.io/ysocialoss/api@sha256:` + digest + `"}}}`,
		"unknown service": `{` + base + `,"services":{"db":{"image":"ghcr.io/ysocialoss/api@sha256:` + digest + `"}}}`,
		"bad slug":        `{"version":1,"kind":"teardown","slug":"../x"}`,
		"bad ttl":         `{"version":1,"kind":"deploy","slug":"a-1a2b","data":"keep","seedProfile":"standard","ttl":"90d"}`,
		"teardown extras": `{"version":1,"kind":"teardown","slug":"a-1a2b","ttl":"7d"}`,
		"trailing data":   `{"version":1,"kind":"teardown","slug":"a-1a2b"} {}`,
		"version":         `{"version":2,"kind":"teardown","slug":"a-1a2b"}`,
	}
	for name, body := range cases {
		if _, err := Parse([]byte(body), registry); err == nil {
			t.Errorf("%s: accepted", name)
		}
	}
}
