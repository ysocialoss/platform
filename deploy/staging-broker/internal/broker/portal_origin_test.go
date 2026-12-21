package broker

import (
	"net/http/httptest"
	"testing"
)

func TestSameOrigin(t *testing.T) {
	cases := []struct {
		name   string
		site   string
		origin string
		want   bool
	}{
		{"fetch metadata same-origin with a null origin", "same-origin", "null", true},
		{"fetch metadata same-origin with the matching origin", "same-origin", "https://ys-staging.cns-preview.de", true},
		{"fetch metadata cross-site", "cross-site", "https://ys-staging.cns-preview.de", false},
		{"fetch metadata same-site", "same-site", "https://ys-staging.cns-preview.de", false},
		{"no fetch metadata, matching origin", "", "https://ys-staging.cns-preview.de", true},
		{"no fetch metadata, other origin", "", "https://example.com", false},
		{"no fetch metadata, no origin", "", "", false},
	}
	for _, c := range cases {
		t.Run(c.name, func(t *testing.T) {
			r := httptest.NewRequest("POST", "/action", nil)
			if c.site != "" {
				r.Header.Set("Sec-Fetch-Site", c.site)
			}
			if c.origin != "" {
				r.Header.Set("Origin", c.origin)
			}
			if got := sameOrigin(r, "ys-staging.cns-preview.de"); got != c.want {
				t.Fatalf("got %v, want %v", got, c.want)
			}
		})
	}
}
