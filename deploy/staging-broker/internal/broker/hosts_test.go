package broker

import "testing"

func TestHostsStayOneLevelBelowTheZone(t *testing.T) {
	h := Hosts{Zone: "cns-preview.de", Prefix: "ys-"}
	if got := h.Env("feat-x-bc0e", "api"); got != "ys-feat-x-bc0e-api.cns-preview.de" {
		t.Fatalf("env host %q", got)
	}
	if got := h.Portal(); got != "ys-staging.cns-preview.de" {
		t.Fatalf("portal host %q", got)
	}
	cases := []struct {
		host, slug, part string
		portal, ok       bool
	}{
		{"ys-feat-x-bc0e-web.cns-preview.de", "feat-x-bc0e", "web", false, true},
		{"YS-feat-x-bc0e-admin.cns-preview.de", "feat-x-bc0e", "admin", false, true},
		{"ys-staging.cns-preview.de", "", "", true, true},
		{"ys-feat-x-bc0e-mail.cns-preview.de", "", "", false, false},
		{"feat-x-bc0e-web.cns-preview.de", "", "", false, false},
		{"ys-feat-x-bc0e-web.stg.cns-preview.de", "", "", false, false},
		{"ys-feat-x-bc0e-web.cns-preview.de.evil.example", "", "", false, false},
		{"ys--web.cns-preview.de", "", "", false, false},
	}
	for _, c := range cases {
		slug, part, portal, ok := h.Parse(c.host)
		if slug != c.slug || part != c.part || portal != c.portal || ok != c.ok {
			t.Errorf("%s: got %q %q %v %v", c.host, slug, part, portal, ok)
		}
	}
}
