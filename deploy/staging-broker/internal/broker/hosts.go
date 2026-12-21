package broker

import "strings"

type Hosts struct {
	Zone   string
	Prefix string
}

var hostParts = []string{"web", "api", "admin"}

func (h Hosts) Env(slug, part string) string {
	return h.Prefix + slug + "-" + part + "." + h.Zone
}

func (h Hosts) Portal() string {
	return h.Prefix + "staging." + h.Zone
}

func (h Hosts) Parse(host string) (slug, part string, portal, ok bool) {
	host = strings.ToLower(host)
	if host == h.Portal() {
		return "", "", true, true
	}
	label, found := strings.CutSuffix(host, "."+h.Zone)
	if !found || strings.Contains(label, ".") {
		return "", "", false, false
	}
	label, found = strings.CutPrefix(label, h.Prefix)
	if !found {
		return "", "", false, false
	}
	cut := strings.LastIndex(label, "-")
	if cut <= 0 {
		return "", "", false, false
	}
	for _, p := range hostParts {
		if label[cut+1:] == p {
			return label[:cut], p, false, true
		}
	}
	return "", "", false, false
}
