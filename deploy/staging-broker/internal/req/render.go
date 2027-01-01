package req

import (
	"encoding/json"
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
	quotedPattern = regexp.MustCompile(`(?m)^\*\*(?:In reply to|Quoting)\*\*[^\n]*\n\n(?:>[^\n]*(?:\n|$))+\n?`)
	urlPattern    = regexp.MustCompile("https?://[^\\s<>\\[\\]`]+")
	mentionStart  = regexp.MustCompile(`(^|[^\p{L}\p{N}_])@([\p{L}\p{N}_])`)
	orderedStart  = regexp.MustCompile(`^(\d+)([.)])`)
	inlineEscapes = strings.NewReplacer(`\`, `\\`, "`", "\\`", `*`, `\*`, `_`, `\_`, `[`, `\[`, `]`, `\]`, `<`, `\<`, `>`, `\>`, `~`, `\~`, `|`, `\|`, `{`, `\{`, `}`, `\}`, `&`, `\&`)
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

func plain(text string) string {
	return inlineEscapes.Replace(mentionStart.ReplaceAllString(text, "${1}@\u200b${2}"))
}

func escapeLine(line string) string {
	line = strings.TrimLeft(line, " \t")
	var out strings.Builder
	last := 0
	for _, m := range urlPattern.FindAllStringIndex(line, -1) {
		out.WriteString(plain(line[last:m[0]]))
		out.WriteString(line[m[0]:m[1]])
		last = m[1]
	}
	out.WriteString(plain(line[last:]))
	escaped := out.String()
	if escaped != "" && strings.ContainsRune("#-+=", rune(escaped[0])) {
		return `\` + escaped
	}
	return orderedStart.ReplaceAllString(escaped, `${1}\${2}`)
}

func escape(text string) string {
	lines := strings.Split(text, "\n")
	for i, line := range lines {
		lines[i] = escapeLine(line)
	}
	for i := range len(lines) - 1 {
		if lines[i] != "" && lines[i+1] != "" {
			lines[i] += "  "
		}
	}
	return strings.TrimSpace(strings.Join(lines, "\n"))
}

func mention(handle string) string {
	return "@\u200b" + inlineEscapes.Replace(handle)
}

func quote(text string) string {
	lines := strings.Split(text, "\n")
	for i, line := range lines {
		if line == "" {
			lines[i] = ">"
			continue
		}
		lines[i] = "> " + line
	}
	return strings.Join(lines, "\n")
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

func images(list []ysocial.Image, base string) string {
	embeds := make([]string, len(list))
	for i, image := range list {
		embeds[i] = "![Image " + strconv.Itoa(i+1) + "](" + base + "/api/post-images/" + image.ID + ")"
	}
	return strings.Join(embeds, "\n\n")
}

func join(blocks ...string) string {
	var out []string
	for _, block := range blocks {
		if block != "" {
			out = append(out, block)
		}
	}
	return strings.Join(out, "\n\n")
}

func render(p ysocial.Post, topic, base string) (string, string) {
	text := strip(p.Content, topic)
	blocks := []string{"*Automatically created from a ysocial request post by a user*", escape(text), images(p.Images, base)}
	if other, lead, ok := referenced(p); ok {
		if quoted := join(escape(truncate(strip(other.Content, topic), quoteLimit)), images(other.Images, base)); quoted != "" {
			blocks = append(blocks, "**"+lead+"** "+mention(other.Author.Handle)+":", quote(quoted))
		}
	}
	if extra := attachments(p); len(extra) > 0 {
		blocks = append(blocks, "Also attached: "+strings.Join(extra, ", ")+" (see the post)")
	}
	blocks = append(blocks, "---", "*Request post from "+mention(p.Author.Handle)+"* [Post link]("+base+"/posts/"+p.ID+")")
	return title(p, text), join(blocks...)
}

type links struct {
	any    *regexp.Regexp
	footer *regexp.Regexp
}

func linkPatterns(base string) links {
	prefix := regexp.QuoteMeta(base+"/posts/") + `([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})`
	return links{
		any:    regexp.MustCompile(prefix),
		footer: regexp.MustCompile(`\[[*_]*Post link[*_]*\]\(` + prefix + `\)`),
	}
}
