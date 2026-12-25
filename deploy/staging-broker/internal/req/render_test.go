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
	want := "<p><em>Automatically created from a ysocial request post by a user</em></p>" +
		"<p>&lt;script&gt;alert(1)&lt;/script&gt; &amp; more<br>second line</p><p>new block</p>" +
		`<p><a href="` + base + `/api/post-images/` + id(9) + `">Image 1</a></p>` +
		"<p>Also attached: poll (see the post)</p>" +
		`<p><em>Request post from @ada</em> <a href="` + base + `/posts/` + id(1) + `">Post link</a></p>`
	if body != want {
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
		`<em><a target="_blank" rel="noopener noreferrer" href="` + base + `/posts/` + id(1) + `">Post link</a></em>`,
		`<a class="x" href="` + base + `/posts/` + id(1) + `" rel="noopener"><em>Post link</em></a>`,
	} {
		if m := patterns.footer.FindStringSubmatch(body); m == nil || m[1] != id(1) {
			t.Errorf("no match in %s", body)
		}
	}
}
