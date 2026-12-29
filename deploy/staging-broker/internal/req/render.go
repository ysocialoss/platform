package req

import (
	"encoding/json"
	"html"
	"regexp"
	"strconv"
	"strings"
	"unicode"
	"unicode/utf8"

	"github.com/ysocialoss/platform/deploy/staging-broker/internal/ysocial"
)

const (
	titleLimit = 120
	quoteLimit = 1000
)

var (
	tagPattern    = regexp.MustCompile(`#(\p{L}[\p{L}\p{N}_]*)`)
	spacePattern  = regexp.MustCompile(`[ \t]{2,}`)
	blankPattern  = regexp.MustCompile(`\n{3,}`)
	quotedPattern = regexp.MustCompile(`(?s)<p[^>]*>\s*(?:In reply to|Quoting) @[^<]*</p>\s*<blockquote[^>]*>.*?</blockquote>`)
)

func wordRune(r rune) bool {
	return unicode.IsLetter(r) || unicode.IsNumber(r) || r == '_'
}

func stripLine(line, topic string) (string, bool) {
	var out strings.Builder
	last := 0
	for _, m := range tagPattern.FindAllStringSubmatchIndex(line, -1) {
		if !strings.EqualFold(line[m[2]:m[3]], topic) {
			continue
		}
		if before, size := utf8.DecodeLastRuneInString(line[:m[0]]); size > 0 && (wordRune(before) || strings.ContainsRune("&/#", before)) {
			continue
		}
		if strings.HasPrefix(line[m[1]:], "#") {
			continue
		}
		out.WriteString(line[last:m[0]])
		last = m[1]
	}
	if last == 0 {
		return line, false
	}
	out.WriteString(line[last:])
	cleaned := strings.TrimSpace(spacePattern.ReplaceAllString(out.String(), " "))
	return strings.TrimSpace(strings.TrimPrefix(cleaned, ":")), true
}

func strip(content, topic string) string {
	var lines []string
	for _, line := range strings.Split(strings.ReplaceAll(content, "\r\n", "\n"), "\n") {
		cleaned, changed := stripLine(line, topic)
		if changed && cleaned == "" {
			continue
		}
		lines = append(lines, cleaned)
	}
	return strings.TrimSpace(blankPattern.ReplaceAllString(strings.Join(lines, "\n"), "\n\n"))
}

func present(raw json.RawMessage) bool {
	return len(raw) > 0 && string(raw) != "null"
}

func attachments(p ysocial.Post) []string {
	var out []string
	for _, a := range []struct {
		name string
		raw  json.RawMessage
	}{{"GIF", p.Gif}, {"voice message", p.Voice}, {"poll", p.Poll}, {"song", p.Song}} {
		if present(a.raw) {
			out = append(out, a.name)
		}
	}
	return out
}

func empty(p ysocial.Post, topic string) bool {
	quoting := p.Quote != nil && p.Quote.Post != nil
	return strip(p.Content, topic) == "" && len(p.Images) == 0 && len(attachments(p)) == 0 && !quoting
}

func truncate(text string, limit int) string {
	runes := []rune(text)
	if len(runes) <= limit {
		return text
	}
	cut := string(runes[:limit])
	if space := strings.LastIndexByte(cut, ' '); space > len(cut)/2 {
		cut = cut[:space]
	}
	return strings.TrimSpace(cut) + "..."
}

func title(p ysocial.Post, text string) string {
	for _, line := range strings.Split(text, "\n") {
		if words := strings.Fields(line); len(words) > 0 {
			return truncate(strings.Join(words, " "), titleLimit)
		}
	}
	return "Request from @" + p.Author.Handle
}

func paragraphs(text string) string {
	var out strings.Builder
	for _, block := range strings.Split(text, "\n\n") {
		if strings.TrimSpace(block) == "" {
			continue
		}
		out.WriteString("<p>" + strings.ReplaceAll(html.EscapeString(block), "\n", "<br>") + "</p>")
	}
	return out.String()
}

func referenced(p ysocial.Post) (ysocial.Post, string, bool) {
	if p.Quote != nil && p.Quote.Post != nil {
		return *p.Quote.Post, "Quoting", true
	}
	for _, a := range p.Ancestors {
		if p.ParentID != "" && a.ID == p.ParentID {
			return a, "In reply to", true
		}
	}
	return ysocial.Post{}, "", false
}

func imageLinks(images []ysocial.Image, base string) string {
	if len(images) == 0 {
		return ""
	}
	links := make([]string, len(images))
	for i, image := range images {
		links[i] = `<a href="` + html.EscapeString(base+"/api/post-images/"+image.ID) + `">Image ` + strconv.Itoa(i+1) + `</a>`
	}
	return "<p>" + strings.Join(links, ", ") + "</p>"
}

func render(p ysocial.Post, topic, base string) (string, string) {
	text := strip(p.Content, topic)
	var body strings.Builder
	body.WriteString("<p><em>Automatically created from a ysocial request post by a user</em></p>")
	body.WriteString(paragraphs(text))
	body.WriteString(imageLinks(p.Images, base))
	if other, lead, ok := referenced(p); ok {
		if quoted := paragraphs(truncate(strip(other.Content, topic), quoteLimit)) + imageLinks(other.Images, base); quoted != "" {
			body.WriteString("<p>" + lead + " @" + html.EscapeString(other.Author.Handle) + ":</p><blockquote>" + quoted + "</blockquote>")
		}
	}
	if extra := attachments(p); len(extra) > 0 {
		body.WriteString("<p>Also attached: " + strings.Join(extra, ", ") + " (see the post)</p>")
	}
	body.WriteString("<p><em>Request post from @" + html.EscapeString(p.Author.Handle) + `</em> <a href="` + html.EscapeString(base+"/posts/"+p.ID) + `">Post link</a></p>`)
	return title(p, text), body.String()
}

type links struct {
	any    *regexp.Regexp
	footer *regexp.Regexp
}

func linkPatterns(base string) links {
	prefix := regexp.QuoteMeta(base+"/posts/") + `([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})`
	return links{
		any:    regexp.MustCompile(prefix),
		footer: regexp.MustCompile(`<a\b[^>]*href="` + prefix + `"[^>]*>(?:\s*<[^>]+>)*\s*Post link`),
	}
}
