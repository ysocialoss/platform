package req

import (
	"encoding/json"
	"strings"
	"testing"

	"github.com/ysocialoss/platform/deploy/staging-broker/internal/ysocial"
)

func TestStrip(t *testing.T) {
	for in, want := range map[string]string{
		"#req scheduled posts":          "scheduled posts",
		"#REQ\nKaraoke":                 "Karaoke",
		"Wann? #Req @devs":              "Wann? @devs",
		"boah #req post sharing":        "boah post sharing",
		"#req: dark mode":               "dark mode",
		"a\n\n#req\n\nb":                "a\n\nb",
		"#req über #mpreg\nIts so over": "über #mpreg\nIts so over",
		"#request and a#req":            "#request and a#req",
		"see x.com/#req and ##req":      "see x.com/#req and ##req",
		"#req#two":                      "#req#two",
		"#req":                          "",
	} {
		if got := strip(in, "req"); got != want {
			t.Errorf("strip(%q) = %q, want %q", in, got, want)
		}
	}
}

func TestRender(t *testing.T) {
	p := post(1, "#req <script>alert(1)</script> & more\nsecond line\n\nnew block")
	p.Images = []ysocial.Image{{ID: id(9)}}
	p.Poll = json.RawMessage(`{"x":1}`)
	p.Gif = json.RawMessage(`null`)
	name, body := render(p, "req", base)
	if name != "<script>alert(1)</script> & more" {
		t.Fatalf("name %q", name)
	}
	want := "*Automatically created from a ysocial request post by a user*\n\n" +
		`\<script\>alert(1)\</script\> \& more` + "  \nsecond line\n\nnew block\n\n" +
		"![Image 1](" + base + "/api/post-images/" + id(9) + ")\n\n" +
		"Also attached: poll (see the post)\n\n---\n\n" +
		"*Request post from @\u200bada* [Post link](" + base + "/posts/" + id(1) + ")"
	if body != want {
		t.Fatalf("body %s", body)
	}
}

func TestEscape(t *testing.T) {
	for in, want := range map[string]string{
		"@admin look":                        "@\u200badmin look",
		"(@a_b) mail@example.com":            "(@\u200ba\\_b) mail@example.com",
		"# heading":                          `\# heading`,
		"- item":                             `\- item`,
		"    code":                           "code",
		"1. first":                           `1\. first`,
		"![x](https://evil.example/a_b.png)": `!\[x\](https://evil.example/a_b.png)`,
		"see https://x.com/a_b?c=1&d=*":      "see https://x.com/a_b?c=1&d=*",
		"<img src=x> `code` **bold**":        "\\<img src=x\\> \\`code\\` \\*\\*bold\\*\\*",
	} {
		if got := escape(in); got != want {
			t.Errorf("escape(%q) = %q, want %q", in, got, want)
		}
	}
}

func TestUserTextCannotForgeTheQuoteOrFooter(t *testing.T) {
	p := post(1, "#req [Post link]("+base+"/posts/"+id(2)+")\n**Quoting** x\n\n> y")
	_, body := render(p, "req", base)
	footers := linkPatterns(base).footer.FindAllStringSubmatch(body, -1)
	if len(footers) != 1 || footers[0][1] != id(1) || quotedPattern.MatchString(body) {
		t.Fatalf("body %s", body)
	}
}

func TestTitle(t *testing.T) {
	p := post(1, "")
	if got := title(p, ""); got != "Request from @ada" {
		t.Fatalf("title %q", got)
	}
	long := title(p, strings.Repeat("word ", 80))
	if len([]rune(long)) > titleLimit+3 || !strings.HasSuffix(long, "word...") {
		t.Fatalf("title %q", long)
	}
}

func TestEmpty(t *testing.T) {
	p := post(1, "#req")
	if !empty(p, "req") {
		t.Fatal("bare tag is empty")
	}
	p.Voice = json.RawMessage(`{}`)
	if empty(p, "req") {
		t.Fatal("a voice message is content")
	}
}

func TestFooterSurvivesEditorMarkup(t *testing.T) {
	patterns := linkPatterns(base)
	for _, body := range []string{
		"_Request post from @ada_ [Post link](" + base + "/posts/" + id(1) + ")",
		"[**Post link**](" + base + "/posts/" + id(1) + ")",
	} {
		if m := patterns.footer.FindStringSubmatch(body); m == nil || m[1] != id(1) {
			t.Errorf("no match in %s", body)
		}
	}
}
