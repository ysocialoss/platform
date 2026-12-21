package slug

import (
	"crypto/sha1"
	"encoding/hex"
	"regexp"
	"strings"
)

var pattern = regexp.MustCompile(`^[a-z0-9][a-z0-9-]{0,23}$`)

func Valid(slug string) bool {
	return pattern.MatchString(slug)
}

func FromBranch(branch string) string {
	var out strings.Builder
	dash := false
	for i := 0; i < len(branch); i++ {
		c := branch[i]
		if c >= 'A' && c <= 'Z' {
			c += 'a' - 'A'
		}
		if (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') {
			out.WriteByte(c)
			dash = false
		} else if !dash {
			out.WriteByte('-')
			dash = true
		}
	}
	base := strings.Trim(out.String(), "-")
	if len(base) > 19 {
		base = base[:19]
	}
	base = strings.TrimRight(base, "-")
	if base == "" {
		base = "branch"
	}
	sum := sha1.Sum([]byte(branch))
	return base + "-" + hex.EncodeToString(sum[:])[:4]
}
