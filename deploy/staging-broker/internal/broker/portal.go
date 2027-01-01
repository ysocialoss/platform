package broker

import (
	"archive/zip"
	"context"
	"errors"
	"html/template"
	"io"
	"net/http"
	"os"
	"path"
	"strconv"
	"strings"
	"time"
)

type Portal struct {
	Broker *Broker
	Hosts  Hosts
	Repo   string
}

type envView struct {
	Env
	Status    string
	Hosts     map[string]string
	Expires   string
	DrainAt   string
	RunURL    string
	PRURL     string
	APK       bool
	Passwords []persona
	Work      []workItem
}

type workItem struct {
	Key, State string
}

type persona struct {
	Name, Password string
}

func (p *Portal) view(ctx context.Context, e Env, secrets bool) envView {
	v := envView{Env: e, Status: status(e), Hosts: map[string]string{}}
	for _, part := range hostParts {
		if (part == "admin" || part == "web") && e.Input(part) == "" {
			continue
		}
		v.Hosts[part] = "https://" + p.Hosts.Env(e.Slug(), part)
	}
	if t := e.Time(annExpires); !t.IsZero() {
		v.Expires = t.Format("2 Jan 15:04 MST")
	}
	if t := e.Time(annDrainAt); !t.IsZero() {
		v.DrainAt = t.Format("2 Jan 15:04 MST")
	}
	v.RunURL = "https://github.com/" + p.Repo + "/actions/runs/" + e.Ann(annRun)
	if pr := e.Ann(annPR); pr != "" {
		v.PRURL = "https://github.com/" + p.Repo + "/pull/" + pr
	}
	v.APK = e.Ann(annAPKRun) != ""
	for _, key := range e.Items() {
		w := workItem{Key: key}
		if p.Broker.Issues != nil {
			if issue, ok := p.Broker.Issues.issue(key); ok {
				w.State = issue.Stage()
			}
		}
		v.Work = append(v.Work, w)
	}
	if secrets {
		values, err := p.Broker.Store.Secret(ctx, Credentials(e.Slug()))
		if err == nil {
			for _, name := range Personas {
				v.Passwords = append(v.Passwords, persona{name, values[PasswordKey(name)]})
			}
		}
	}
	return v
}

func (p *Portal) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	host := strings.ToLower(strings.Split(r.Host, ":")[0])
	w.Header().Set("Cache-Control", "no-store")
	w.Header().Set("X-Frame-Options", "DENY")
	w.Header().Set("Referrer-Policy", "no-referrer")
	w.Header().Set("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; form-action 'self'; frame-ancestors 'none'")
	if r.Method == http.MethodPost && !sameOrigin(r, host) {
		http.Error(w, "Cross-site request refused.", http.StatusForbidden)
		return
	}
	slug, _, portal, ok := p.Hosts.Parse(host)
	switch {
	case !ok:
		http.NotFound(w, r)
	case portal:
		p.portal(w, r)
	default:
		p.wakePage(w, r, slug)
	}
}

func sameOrigin(r *http.Request, host string) bool {
	if site := r.Header.Get("Sec-Fetch-Site"); site != "" {
		return site == "same-origin"
	}
	return r.Header.Get("Origin") == "https://"+host
}

func (p *Portal) find(ctx context.Context, slug string) (Env, bool) {
	envs, err := p.Broker.List(ctx)
	if err != nil {
		return Env{}, false
	}
	for _, e := range envs {
		if e.Slug() == slug {
			return e, true
		}
	}
	return Env{}, false
}

func (p *Portal) portal(w http.ResponseWriter, r *http.Request) {
	ctx := r.Context()
	switch {
	case r.Method == http.MethodGet && r.URL.Path == "/":
		envs, err := p.Broker.List(ctx)
		if err != nil {
			http.Error(w, "The environment list is unavailable.", http.StatusServiceUnavailable)
			return
		}
		views := make([]envView, 0, len(envs))
		for _, e := range envs {
			views = append(views, p.view(ctx, e, true))
		}
		render(w, portalPage, map[string]any{"Envs": views, "Repo": p.Repo})
	case r.Method == http.MethodGet && strings.HasPrefix(r.URL.Path, "/apk/"):
		p.apk(w, r, path.Base(r.URL.Path))
	case r.Method == http.MethodPost && r.URL.Path == "/action":
		if err := r.ParseForm(); err != nil {
			http.Error(w, "Bad form.", http.StatusBadRequest)
			return
		}
		slug, action := r.PostForm.Get("slug"), r.PostForm.Get("action")
		var err error
		switch action {
		case "wake":
			_, err = p.Broker.Wake(ctx, slug)
		case "sleep":
			_, err = p.Broker.Sleep(ctx, slug)
		case "pin":
			_, err = p.Broker.Pin(ctx, slug, true)
		case "unpin":
			_, err = p.Broker.Pin(ctx, slug, false)
		case "extend":
			_, err = p.Broker.ExtendTTL(ctx, slug)
		case "teardown":
			if r.PostForm.Get("confirm") != slug {
				err = errors.New("type the environment name to confirm the teardown")
			} else {
				_, err = p.Broker.Teardown(ctx, slug, "the portal")
			}
		default:
			err = errors.New("unknown action")
		}
		if err != nil {
			w.WriteHeader(http.StatusConflict)
			render(w, messagePage, map[string]any{"Message": err.Error(), "Back": "/#" + slug})
			return
		}
		p.Broker.Log.Info("portal action", "slug", slug, "action", action)
		http.Redirect(w, r, "/#"+slug, http.StatusSeeOther)
	default:
		http.NotFound(w, r)
	}
}

func (p *Portal) wakePage(w http.ResponseWriter, r *http.Request, slug string) {
	ctx := r.Context()
	e, ok := p.find(ctx, slug)
	if !ok {
		w.WriteHeader(http.StatusNotFound)
		render(w, messagePage, map[string]any{"Message": "There is no staging environment called " + slug + "."})
		return
	}
	if r.Method == http.MethodPost {
		if _, err := p.Broker.Wake(ctx, slug); err != nil {
			w.WriteHeader(http.StatusConflict)
			render(w, messagePage, map[string]any{"Message": err.Error(), "Back": "/"})
			return
		}
		http.Redirect(w, r, r.URL.Path, http.StatusSeeOther)
		return
	}
	w.WriteHeader(http.StatusServiceUnavailable)
	render(w, wakePage, map[string]any{"Env": p.view(ctx, e, false), "Waking": e.Awake(), "Portal": "https://" + p.Hosts.Portal() + "/#" + slug})
}

func (p *Portal) apk(w http.ResponseWriter, r *http.Request, slug string) {
	ctx := r.Context()
	e, ok := p.find(ctx, slug)
	run, _ := strconv.ParseInt(e.Ann(annAPKRun), 10, 64)
	if !ok || run == 0 {
		http.NotFound(w, r)
		return
	}
	ctx, cancel := context.WithTimeout(ctx, 5*time.Minute)
	defer cancel()
	stream, err := p.Broker.GitHub.ArtifactStream(ctx, run, apkArtifact)
	if err != nil {
		http.Error(w, "The APK of this deploy is no longer available.", http.StatusNotFound)
		return
	}
	defer stream.Close()
	file, err := os.CreateTemp("", "apk-*.zip")
	if err != nil {
		http.Error(w, "No space for the download.", http.StatusInternalServerError)
		return
	}
	defer os.Remove(file.Name())
	defer file.Close()
	const limit = 400 << 20
	size, err := io.Copy(file, io.LimitReader(stream, limit+1))
	if err != nil || size > limit {
		http.Error(w, "The APK could not be fetched.", http.StatusBadGateway)
		return
	}
	archive, err := zip.NewReader(file, size)
	if err != nil {
		http.Error(w, "The APK artifact is damaged.", http.StatusBadGateway)
		return
	}
	for _, entry := range archive.File {
		if !strings.HasSuffix(entry.Name, ".apk") {
			continue
		}
		content, err := entry.Open()
		if err != nil {
			break
		}
		defer content.Close()
		w.Header().Set("Content-Type", "application/vnd.android.package-archive")
		w.Header().Set("Content-Disposition", `attachment; filename="ysocial-`+slug+`.apk"`)
		w.Header().Set("Content-Length", strconv.FormatUint(entry.UncompressedSize64, 10))
		io.Copy(w, content)
		return
	}
	http.Error(w, "The artifact holds no APK.", http.StatusBadGateway)
}

func render(w http.ResponseWriter, t *template.Template, data any) {
	w.Header().Set("Content-Type", "text/html; charset=utf-8")
	if err := t.Execute(w, data); err != nil {
		http.Error(w, "Rendering failed.", http.StatusInternalServerError)
	}
}

const style = `<style>
:root{color-scheme:light dark;font-family:system-ui,sans-serif;line-height:1.45}
body{max-width:62rem;margin:2rem auto;padding:0 1rem}
section{border:1px solid #8884;border-radius:10px;padding:1rem 1.25rem;margin:1rem 0}
h1{font-size:1.4rem}h2{font-size:1.1rem;margin:0 0 .25rem}
.status{display:inline-block;padding:.05rem .5rem;border-radius:99px;background:#8882;font-size:.85rem}
.awake{background:#2a72}.draining,.failed{background:#d443}
table{border-collapse:collapse;font-size:.9rem}td{padding:.15rem .75rem .15rem 0}
code{font-family:ui-monospace,monospace}
form{display:inline}button{margin:.5rem .25rem 0 0;padding:.3rem .8rem;border-radius:6px;border:1px solid #8886;background:none;color:inherit;cursor:pointer}
details{margin-top:.5rem}.overview h3{font-size:1rem;margin:.75rem 0 .25rem}.overview ul{margin:0;padding-left:1.25rem}.muted{opacity:.7;font-size:.9rem}
</style>`

var portalPage = template.Must(template.New("portal").Parse(`<!doctype html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>ysocial staging</title>` + style + `</head><body>
<h1>ysocial staging environments</h1>
<p class="muted">Start one with the <a href="https://github.com/{{.Repo}}/actions/workflows/staging.yml">staging workflow</a> on your branch.</p>
<details class="overview"><summary>How GitHub and YouTrack are linked</summary>
<h3>GitHub</h3>
<ul>
<li>Running the <a href="https://github.com/{{.Repo}}/actions/workflows/staging.yml">staging workflow</a> on a branch builds it and registers one environment here. The main branch is refused.</li>
<li>Only allow-listed GitHub users can start an environment.</li>
<li>Run the workflow again to update an environment with new commits. Deleting the branch, for example after the pull request is merged, removes the environment.</li>
<li>Each card links the build run and the pull request of its branch.</li>
</ul>
<h3>YouTrack</h3>
<ul>
<li>An issue is linked when its ID, like <code>YSOCIAL-12</code>, is in the branch name or a pull request title.</li>
<li><b>Test</b> wakes the environment and extends its lifetime. <b>In Progress</b> or <b>Code Review</b> after testing, or <b>Ready to merge</b> or <b>GDPR Review</b> puts it to sleep.</li>
<li>Any resolved state starts the removal, unless the environment is pinned or the issue has the <code>keep-staging</code> tag.</li>
<li>The broker keeps one comment on each linked issue with the current environment status.</li>
</ul>
<h3>Lifetime</h3>
<ul>
<li>Idle environments sleep and keep their data. Environments past their lifetime or marked for removal are deleted after a grace period shown on the card.</li>
</ul>
</details>
{{range .Envs}}<section id="{{.Slug}}">
<h2>{{.Slug}} <span class="status {{.Phase}}">{{.Status}}</span>{{if .Pinned}} <span class="status">pinned</span>{{end}}</h2>
<div class="muted">{{.Branch}} at <code>{{printf "%.7s" .SHA}}</code> by {{.Owner}}{{if .PRURL}} · <a href="{{.PRURL}}">pull request</a>{{end}} · <a href="{{.RunURL}}">build</a>{{if .Expires}} · ends {{.Expires}}{{end}}{{if .DrainAt}} · removal {{.DrainAt}}{{end}}</div>
<div class="muted">YouTrack: {{range .Work}}<code>{{.Key}}</code>{{if .State}} ({{.State}}){{end}} {{else}}no linked issue{{end}}</div>
{{with .Ann "staging.ysocial.dev/message"}}<p>{{.}}</p>{{end}}
<p>{{range $k, $v := .Hosts}}<a href="{{$v}}">{{$k}}</a> &nbsp; {{end}}{{if .APK}}<a href="/apk/{{.Slug}}">Android APK</a>{{end}}</p>
{{if .Passwords}}<details><summary>Test accounts</summary><table>{{range .Passwords}}<tr><td>{{.Name}}</td><td><code>{{.Password}}</code></td></tr>{{end}}</table></details>{{end}}
<form method="post" action="/action"><input type="hidden" name="slug" value="{{.Slug}}">
{{if .Awake}}<button name="action" value="sleep">Sleep</button>{{else}}<button name="action" value="wake">Wake</button>{{end}}
{{if .Pinned}}<button name="action" value="unpin">Unpin</button>{{else}}<button name="action" value="pin">Pin</button>{{end}}
<button name="action" value="extend">Extend by 3 days</button></form>
<details><summary>Tear down</summary><form method="post" action="/action"><input type="hidden" name="slug" value="{{.Slug}}"><input name="confirm" placeholder="{{.Slug}}" autocomplete="off"> <button name="action" value="teardown">Tear down now</button></form></details>
</section>{{else}}<p>No environments right now.</p>{{end}}
</body></html>`))

var wakePage = template.Must(template.New("wake").Parse(`<!doctype html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">{{if .Waking}}<meta http-equiv="refresh" content="5">{{end}}<title>{{.Env.Slug}} is {{.Env.Status}}</title>` + style + `</head><body>
<h1>{{.Env.Slug}} is {{.Env.Status}}</h1>
{{if .Waking}}<p>The environment is starting. This page reloads by itself and shows the app once it is up.</p>
{{else}}<p>This staging environment sleeps while nobody uses it. Its data is kept.</p>
<form method="post"><button>Wake it up</button></form>{{end}}
<p class="muted"><a href="{{.Portal}}">Open the portal</a></p>
</body></html>`))

var messagePage = template.Must(template.New("message").Parse(`<!doctype html><html lang="en"><head><meta charset="utf-8"><title>ysocial staging</title>` + style + `</head><body><p>{{.Message}}</p>{{if .Back}}<p><a href="{{.Back}}">Back</a></p>{{end}}</body></html>`))
