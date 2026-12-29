package broker

import (
	"context"
	"crypto/ecdh"
	"encoding/base64"
	"encoding/json"
	"errors"
	"io"
	"log/slog"
	"maps"
	"strconv"
	"strings"
	"sync"
	"testing"
	"time"

	"github.com/ysocialoss/platform/deploy/staging-broker/internal/github"
	"github.com/ysocialoss/platform/deploy/staging-broker/internal/kube"
	"github.com/ysocialoss/platform/deploy/staging-broker/internal/plane"
	"github.com/ysocialoss/platform/deploy/staging-broker/internal/slug"
)

type fakeGitHub struct {
	runs      map[string][]github.Run
	artifacts map[int64]string
	apks      map[int64]bool
	branches  map[string]bool
	prs       map[string][]github.PullRequest
}

func (f *fakeGitHub) Runs(_ context.Context, workflow string, _ time.Time) ([]github.Run, error) {
	return f.runs[workflow], nil
}

func (f *fakeGitHub) Artifact(_ context.Context, id int64, _, _ string, _ int64) ([]byte, error) {
	data, ok := f.artifacts[id]
	if !ok {
		return nil, github.ErrNotFound
	}
	return []byte(data), nil
}

func (f *fakeGitHub) ArtifactStream(context.Context, int64, string) (io.ReadCloser, error) {
	return nil, github.ErrNotFound
}

func (f *fakeGitHub) HasArtifact(_ context.Context, id int64, _ string) (bool, error) {
	return f.apks[id], nil
}

func (f *fakeGitHub) BranchExists(_ context.Context, branch string) (bool, error) {
	return f.branches[branch], nil
}

func (f *fakeGitHub) PullRequests(_ context.Context, branch string) ([]github.PullRequest, error) {
	return append([]github.PullRequest(nil), f.prs[branch]...), nil
}

type fakeStore struct {
	mu        sync.Mutex
	providers map[string]kube.Provider
	secrets   map[string]map[string]string
	version   int
}

func (s *fakeStore) clone(p kube.Provider) kube.Provider {
	data, _ := json.Marshal(p)
	var out kube.Provider
	json.Unmarshal(data, &out)
	return out
}

func (s *fakeStore) List(context.Context) ([]kube.Provider, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	var out []kube.Provider
	for _, p := range s.providers {
		out = append(out, s.clone(p))
	}
	return out, nil
}

func (s *fakeStore) Get(_ context.Context, name string) (kube.Provider, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	p, ok := s.providers[name]
	if !ok {
		return kube.Provider{}, kube.ErrNotFound
	}
	return s.clone(p), nil
}

func (s *fakeStore) Create(_ context.Context, p kube.Provider) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	if _, ok := s.providers[p.Metadata.Name]; ok {
		return kube.ErrConflict
	}
	s.version++
	p.Metadata.ResourceVersion = strconv.Itoa(s.version)
	s.providers[p.Metadata.Name] = s.clone(p)
	return nil
}

func (s *fakeStore) Update(_ context.Context, p kube.Provider) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	current, ok := s.providers[p.Metadata.Name]
	if !ok {
		return kube.ErrNotFound
	}
	if current.Metadata.ResourceVersion != p.Metadata.ResourceVersion {
		return kube.ErrConflict
	}
	s.version++
	p.Metadata.ResourceVersion = strconv.Itoa(s.version)
	s.providers[p.Metadata.Name] = s.clone(p)
	return nil
}

func (s *fakeStore) Delete(_ context.Context, name string) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	delete(s.providers, name)
	return nil
}

func (s *fakeStore) Secret(_ context.Context, name string) (map[string]string, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	v, ok := s.secrets[name]
	if !ok {
		return nil, kube.ErrNotFound
	}
	out := map[string]string{}
	for k, x := range v {
		out[k] = x
	}
	return out, nil
}

func (s *fakeStore) PutSecret(_ context.Context, name string, _, values map[string]string) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	s.secrets[name] = values
	return nil
}

func (s *fakeStore) DeleteSecret(_ context.Context, name string) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	delete(s.secrets, name)
	return nil
}

type fakeVerifier struct{ signed map[string]string }

func (v fakeVerifier) Verify(_ context.Context, image, sha string) error {
	if v.signed[image] != sha {
		return errors.New("no matching signatures")
	}
	return nil
}

type fakeProber struct{ ready bool }

func (p *fakeProber) Ready(context.Context, Env) bool { return p.ready }

type harness struct {
	t      *testing.T
	b      *Broker
	gh     *fakeGitHub
	store  *fakeStore
	signed map[string]string
	prober *fakeProber
	now    time.Time
	nextID int64
}

func newHarness(t *testing.T) *harness {
	h := &harness{
		t:      t,
		gh:     &fakeGitHub{runs: map[string][]github.Run{}, artifacts: map[int64]string{}, apks: map[int64]bool{}, branches: map[string]bool{}, prs: map[string][]github.PullRequest{}},
		store:  &fakeStore{providers: map[string]kube.Provider{}, secrets: map[string]map[string]string{}},
		signed: map[string]string{},
		prober: &fakeProber{},
		now:    time.Date(2026, 12, 21, 10, 0, 0, 0, time.UTC),
		nextID: 1000,
	}
	h.b = &Broker{
		Config: Config{
			Repo: "ysocialoss/platform", Registry: "ghcr.io/ysocialoss", Namespace: "staging-system",
			DeployWorkflow: "staging.yml", TeardownFile: "staging-teardown.yml", BuildWorkflow: "staging-build.yml",
			Allowed: map[string]bool{"dev": true, "other": true}, MaxTotal: 8, MaxAwake: 3, MaxPerPerson: 3,
			PushSubject: "https://ys-staging.cns-preview.de",
			IdleAfter:   2 * time.Hour, IntakeWindow: 3 * time.Hour, DryRunDelete: false, DeleteBudget: 3, DeleteWindow: 10 * time.Minute,
		},
		GitHub: h.gh, Store: h.store, Verifier: fakeVerifier{h.signed}, Prober: h.prober,
		Log: slog.New(slog.NewTextHandler(testOut(), nil)),
		Now: func() time.Time { return h.now },
	}
	return h
}

func digest(n int) string { return strings.Repeat(strconv.Itoa(n%10), 64) }

func (h *harness) dispatch(actor, branch string, mutate func(map[string]any)) int64 {
	h.nextID++
	id := h.nextID
	sha := strings.Repeat("c", 39) + strconv.Itoa(int(id%10))
	h.gh.branches[branch] = true
	api := "ghcr.io/ysocialoss/api@sha256:" + digest(int(id))
	web := "ghcr.io/ysocialoss/web@sha256:" + digest(int(id)+1)
	h.signed[api], h.signed[web] = sha, sha
	req := map[string]any{"version": 1, "kind": "deploy", "slug": slug.FromBranch(branch),
		"services": map[string]any{"api": map[string]string{"image": api}, "web": map[string]string{"image": web}},
		"data":     "keep", "seedProfile": "standard", "ttl": "7d"}
	if mutate != nil {
		mutate(req)
	}
	data, _ := json.Marshal(req)
	h.gh.artifacts[id] = string(data)
	h.gh.runs["staging.yml"] = append(h.gh.runs["staging.yml"], github.Run{
		ID: id, Path: ".github/workflows/staging.yml", Event: "workflow_dispatch", Status: "completed", Conclusion: "success",
		HeadBranch: branch, HeadSHA: sha, CreatedAt: h.now, TriggeringActor: github.User{Login: actor},
		ReferencedWorkflows: []github.ReferencedWorkflow{{Path: "ysocialoss/platform/.github/workflows/staging-build.yml@main", Ref: "refs/heads/main"}},
	})
	return id
}

func (h *harness) intake() {
	h.t.Helper()
	if err := h.b.Intake(context.Background()); err != nil {
		h.t.Fatal(err)
	}
}

func (h *harness) lifecycle() {
	h.t.Helper()
	if err := h.b.Lifecycle(context.Background()); err != nil {
		h.t.Fatal(err)
	}
}

func (h *harness) env(branch string) (Env, bool) {
	p, err := h.store.Get(context.Background(), Name(slug.FromBranch(branch)))
	return Env{P: p}, err == nil
}

func TestDispatchCreatesAnEnvironment(t *testing.T) {
	h := newHarness(t)
	h.dispatch("dev", "YS-123-login-rework", nil)
	h.intake()
	e, ok := h.env("YS-123-login-rework")
	if !ok {
		t.Fatal("no environment")
	}
	if e.Slug() != "ys-123-login-rework-3d1d" || e.Phase() != Provisioning || e.Input("awake") != "true" || e.Input("serving") != "false" {
		t.Fatalf("unexpected env %+v", e.P)
	}
	if !strings.HasPrefix(e.Input("api"), "ghcr.io/ysocialoss/api@sha256:") || e.Input("admin") != "" || e.Owner() != "dev" {
		t.Fatalf("unexpected inputs %v", e.P.Spec.DefaultValues)
	}
	creds := h.store.secrets[Credentials(e.Slug())]
	if len(creds["SESSION_ENCRYPTION_KEY"]) != 64 || len(creds) != 4 {
		t.Fatalf("credentials missing: %d keys", len(creds))
	}
	if e.Time(annExpires).Sub(h.now) != 7*24*time.Hour {
		t.Fatalf("expiry %v", e.Time(annExpires))
	}
}

func TestPushKeysAreAPairAndStayTheSame(t *testing.T) {
	h := newHarness(t)
	h.dispatch("dev", "feat/a", nil)
	h.intake()
	name := Credentials(slug.FromBranch("feat/a"))
	first, _ := h.store.Secret(context.Background(), name)
	raw, err := base64.RawURLEncoding.DecodeString(first["VAPID_PRIVATE_KEY"])
	if err != nil {
		t.Fatal(err)
	}
	key, err := ecdh.P256().NewPrivateKey(raw)
	if err != nil {
		t.Fatal(err)
	}
	if public := base64.RawURLEncoding.EncodeToString(key.PublicKey().Bytes()); public != first["VAPID_PUBLIC_KEY"] || len(public) != 87 {
		t.Fatalf("public key %q does not match the private key", first["VAPID_PUBLIC_KEY"])
	}
	if first["VAPID_SUBJECT"] != h.b.Config.PushSubject {
		t.Fatalf("subject %q", first["VAPID_SUBJECT"])
	}
	h.now = h.now.Add(time.Hour)
	h.dispatch("dev", "feat/a", nil)
	h.intake()
	if again, _ := h.store.Secret(context.Background(), name); !maps.Equal(first, again) {
		t.Fatal("a redeploy changed the credentials")
	}
}

func TestRedeployAddsPushKeysToOlderEnvironments(t *testing.T) {
	h := newHarness(t)
	h.dispatch("dev", "feat/a", nil)
	h.intake()
	name := Credentials(slug.FromBranch("feat/a"))
	h.store.secrets[name] = map[string]string{"SESSION_ENCRYPTION_KEY": "old", "SEED_PASSWORD_ADMIN": "kept"}
	h.now = h.now.Add(time.Hour)
	h.dispatch("dev", "feat/a", nil)
	h.intake()
	creds := h.store.secrets[name]
	if creds["SESSION_ENCRYPTION_KEY"] != "old" || creds["SEED_PASSWORD_ADMIN"] != "kept" || creds["VAPID_PUBLIC_KEY"] == "" || len(creds) != 5 {
		t.Fatalf("unexpected credentials: %d keys", len(creds))
	}
}

func TestEnvironmentWithoutWeb(t *testing.T) {
	h := newHarness(t)
	h.dispatch("dev", "feat/api-only", func(r map[string]any) {
		services := r["services"].(map[string]any)
		delete(services, "web")
	})
	h.intake()
	e, ok := h.env("feat/api-only")
	if !ok {
		t.Fatal("no environment without web")
	}
	if e.Input("web") != "" || e.Input("api") == "" {
		t.Fatalf("unexpected inputs %v", e.P.Spec.DefaultValues)
	}
}

func TestEnvironmentWithoutApiIsRejected(t *testing.T) {
	h := newHarness(t)
	h.dispatch("dev", "feat/web-only", func(r map[string]any) {
		delete(r["services"].(map[string]any), "api")
	})
	h.intake()
	if len(h.store.providers) != 0 {
		t.Fatal("created an environment without the api")
	}
}

func TestIntakeRejects(t *testing.T) {
	h := newHarness(t)
	h.dispatch("stranger", "feat/a", nil)
	h.dispatch("dev", "feat/b", func(r map[string]any) { r["slug"] = "someone-else-1234" })
	id := h.dispatch("dev", "feat/c", nil)
	for image := range h.signed {
		if strings.Contains(image, digest(int(id))) {
			delete(h.signed, image)
		}
	}
	h.dispatch("dev", "feat/d", nil)
	runs := h.gh.runs["staging.yml"]
	runs[len(runs)-1].ReferencedWorkflows[0].Ref = "refs/heads/feat/d"
	h.dispatch("dev", "main", nil)
	h.intake()
	if len(h.store.providers) != 0 {
		t.Fatalf("created %d environments", len(h.store.providers))
	}
}

func TestImageFromAnotherCommitIsRejected(t *testing.T) {
	h := newHarness(t)
	h.dispatch("dev", "feat/a", nil)
	for image := range h.signed {
		h.signed[image] = strings.Repeat("d", 40)
	}
	h.intake()
	if len(h.store.providers) != 0 {
		t.Fatal("accepted images signed for another commit")
	}
}

func TestLimits(t *testing.T) {
	h := newHarness(t)
	for i := 0; i < 3; i++ {
		h.dispatch("dev", "feat/dev-"+strconv.Itoa(i), nil)
	}
	h.dispatch("dev", "feat/dev-3", nil)
	for i := 0; i < 5; i++ {
		h.dispatch("other", "feat/other-"+strconv.Itoa(i), nil)
	}
	h.intake()
	if _, ok := h.env("feat/dev-3"); ok {
		t.Fatal("a fourth environment for one person was created")
	}
	if len(h.store.providers) != 6 {
		t.Fatalf("got %d environments", len(h.store.providers))
	}
	awake := 0
	for _, p := range h.store.providers {
		if (Env{P: p}).Awake() {
			awake++
		}
	}
	if awake != 3 {
		t.Fatalf("%d environments awake", awake)
	}
	h2 := newHarness(t)
	h2.b.Config.MaxPerPerson = 10
	for i := 0; i < 9; i++ {
		h2.dispatch("dev", "feat/x-"+strconv.Itoa(i), nil)
	}
	h2.intake()
	if len(h2.store.providers) != 8 {
		t.Fatalf("the ninth environment was not refused: %d", len(h2.store.providers))
	}
}

func TestRedeployMergesAndReseeds(t *testing.T) {
	h := newHarness(t)
	h.dispatch("dev", "feat/a", nil)
	h.intake()
	first, _ := h.env("feat/a")
	oldKey := h.store.secrets[Credentials(first.Slug())]["SESSION_ENCRYPTION_KEY"]
	h.now = h.now.Add(time.Hour)
	h.dispatch("other", "feat/a", func(r map[string]any) {
		r["services"] = map[string]any{}
		r["data"] = "reseed"
		r["seedProfile"] = "bulk"
		r["ttl"] = "3d"
	})
	h.intake()
	e, _ := h.env("feat/a")
	if e.Input("seedImage") != e.Input("api") {
		t.Fatalf("reseed kept the old seed image %q", e.Input("seedImage"))
	}
	if e.Input("api") != first.Input("api") || e.Input("seedNonce") != "2" || e.Input("seedProfile") != "bulk" || e.Owner() != "other" {
		t.Fatalf("unexpected inputs %v", e.P.Spec.DefaultValues)
	}
	if h.store.secrets[Credentials(e.Slug())]["SESSION_ENCRYPTION_KEY"] != oldKey {
		t.Fatal("reseed changed the session key")
	}
	if got := e.Time(annExpires).Sub(h.now); got != 72*time.Hour {
		t.Fatalf("ttl not reset: %v", got)
	}
	h.now = h.now.Add(time.Hour)
	h.dispatch("other", "feat/a", nil)
	h.intake()
	kept, _ := h.env("feat/a")
	if kept.Input("api") == e.Input("api") || kept.Input("seedImage") != e.Input("seedImage") || kept.Input("seedNonce") != "2" {
		t.Fatalf("a keep redeploy touched the seed: %v", kept.P.Spec.DefaultValues)
	}
}

func TestTeardownAfterDeployWins(t *testing.T) {
	h := newHarness(t)
	h.dispatch("dev", "feat/a", nil)
	h.intake()
	h.nextID++
	h.gh.artifacts[h.nextID] = `{"version":1,"kind":"teardown","slug":"` + slug.FromBranch("feat/a") + `"}`
	h.gh.runs["staging-teardown.yml"] = []github.Run{{ID: h.nextID, Path: ".github/workflows/staging-teardown.yml", Event: "workflow_dispatch", Status: "completed", Conclusion: "success", HeadBranch: "main", TriggeringActor: github.User{Login: "dev"}}}
	h.intake()
	h.lifecycle()
	if _, ok := h.env("feat/a"); ok {
		t.Fatal("teardown did not remove the environment")
	}
	if _, ok := h.store.secrets[Credentials(slug.FromBranch("feat/a"))]; ok {
		t.Fatal("credentials were kept")
	}
	h.b.seen = map[int64]time.Time{}
	h.intake()
	if _, ok := h.env("feat/a"); ok {
		t.Fatal("a restart brought the environment back")
	}
}

func TestLifecycle(t *testing.T) {
	h := newHarness(t)
	h.dispatch("dev", "feat/a", nil)
	h.intake()
	h.lifecycle()
	if e, _ := h.env("feat/a"); e.Phase() != Provisioning {
		t.Fatalf("phase %s", e.Phase())
	}
	h.prober.ready = true
	h.now = h.now.Add(time.Minute)
	h.lifecycle()
	if e, _ := h.env("feat/a"); e.Phase() != Awake || e.Input("serving") != "true" {
		t.Fatalf("not awake: %s", e.Phase())
	}
	h.now = h.now.Add(3 * time.Hour)
	h.lifecycle()
	if e, _ := h.env("feat/a"); e.Phase() != Asleep || e.Awake() {
		t.Fatalf("idle environment did not sleep: %s", e.Phase())
	}
	h.gh.prs["feat/a"] = []github.PullRequest{{Number: 9, State: "closed", MergedAt: &h.now}}
	h.now = h.now.Add(10 * time.Minute)
	h.lifecycle()
	e, _ := h.env("feat/a")
	if e.Phase() != Draining || e.Time(annDrainAt) != h.now.Add(prGrace) || e.Ann(annPR) != "9" {
		t.Fatalf("merged PR did not drain: %s %v", e.Phase(), e.Time(annDrainAt))
	}
	if _, err := h.b.Pin(context.Background(), e.Slug(), true); err != nil {
		t.Fatal(err)
	}
	h.now = h.now.Add(7 * time.Hour)
	h.lifecycle()
	if e, ok := h.env("feat/a"); !ok || e.Phase() != Asleep {
		t.Fatal("pin did not rescue the environment")
	}
	if _, err := h.b.Pin(context.Background(), e.Slug(), false); err != nil {
		t.Fatal(err)
	}
	h.now = h.now.Add(10 * time.Minute)
	h.lifecycle()
	h.now = h.now.Add(prGrace + time.Minute)
	h.b.Config.DryRunDelete = true
	h.lifecycle()
	if _, ok := h.env("feat/a"); !ok {
		t.Fatal("dry run deleted the environment")
	}
	h.b.Config.DryRunDelete = false
	h.lifecycle()
	if _, ok := h.env("feat/a"); ok {
		t.Fatal("drained environment was not deleted")
	}
}

func TestDeletionBudget(t *testing.T) {
	h := newHarness(t)
	h.b.Config.MaxPerPerson = 10
	for i := 0; i < 5; i++ {
		h.dispatch("dev", "feat/x-"+strconv.Itoa(i), nil)
	}
	h.intake()
	for i := 0; i < 5; i++ {
		delete(h.gh.branches, "feat/x-"+strconv.Itoa(i))
	}
	h.lifecycle()
	h.now = h.now.Add(2 * time.Hour)
	h.lifecycle()
	if len(h.store.providers) != 2 {
		t.Fatalf("expected 3 deletions, %d left", len(h.store.providers))
	}
	h.now = h.now.Add(11 * time.Minute)
	h.lifecycle()
	if len(h.store.providers) != 0 {
		t.Fatalf("%d left after the window", len(h.store.providers))
	}
}

func TestTTLAndThirtyDayLimit(t *testing.T) {
	h := newHarness(t)
	h.dispatch("dev", "feat/a", func(r map[string]any) { r["ttl"] = "3d" })
	h.intake()
	h.now = h.now.Add(73 * time.Hour)
	h.lifecycle()
	e, _ := h.env("feat/a")
	if e.Phase() != Draining || e.Time(annDrainAt) != h.now.Add(ttlGrace) {
		t.Fatalf("ttl did not drain: %s", e.Phase())
	}
	if _, err := h.b.Pin(context.Background(), e.Slug(), true); err != nil {
		t.Fatal(err)
	}
	h.now = h.now.Add(28 * 24 * time.Hour)
	h.lifecycle()
	if e, _ := h.env("feat/a"); e.Phase() != Draining {
		t.Fatal("pinned environment outlived 30 days")
	}
}

type fakePlane struct {
	items    map[string]plane.Item
	comments map[string]string
}

func (f *fakePlane) Item(_ context.Context, key string) (plane.Item, error) {
	item, ok := f.items[key]
	if !ok {
		return plane.Item{}, plane.ErrNotFound
	}
	return item, nil
}

func (f *fakePlane) UpsertComment(_ context.Context, item plane.Item, id, html string) error {
	f.comments[item.ID+"/"+id] = html
	return nil
}

func TestPlaneStages(t *testing.T) {
	h := newHarness(t)
	fp := &fakePlane{items: map[string]plane.Item{}, comments: map[string]string{}}
	h.b.Plane = &PlaneSync{API: fp, Project: "YS", Testing: "Testing", Ready: "Ready to merge", PinLabel: "keep-staging", Portal: "https://ys-staging.example"}
	set := func(name, group string) {
		fp.items["YS-123"] = plane.Item{ID: "i1", ProjectID: "p1", State: plane.State{Name: name, Group: group}}
	}
	set("In Progress", "started")
	h.prober.ready = true
	h.dispatch("dev", "YS-123-login", nil)
	h.intake()
	h.lifecycle()
	sync := func() {
		if err := h.b.SyncPlane(context.Background()); err != nil {
			t.Fatal(err)
		}
	}
	sync()
	e, _ := h.env("YS-123-login")
	if e.Ann(annItems) != "YS-123" || e.Phase() != Awake {
		t.Fatalf("not bound: %q %s", e.Ann(annItems), e.Phase())
	}
	if !strings.Contains(fp.comments["i1/staging:"+e.Slug()], "ready") {
		t.Fatalf("no status comment: %v", fp.comments)
	}
	h.b.Sleep(context.Background(), e.Slug())
	set("Testing", "started")
	sync()
	if e, _ := h.env("YS-123-login"); e.Phase() != Provisioning {
		t.Fatalf("testing did not wake: %s", e.Phase())
	}
	set("In Progress", "started")
	sync()
	if e, _ := h.env("YS-123-login"); e.Phase() != Asleep {
		t.Fatalf("moving back did not sleep: %s", e.Phase())
	}
	set("Done", "completed")
	sync()
	e, _ = h.env("YS-123-login")
	if e.Phase() != Draining || e.Time(annDrainAt) != h.now.Add(planeGrace) {
		t.Fatalf("done did not drain: %s", e.Phase())
	}
	set("Testing", "started")
	sync()
	if e, _ := h.env("YS-123-login"); e.Phase() != Provisioning {
		t.Fatalf("back to testing did not rescue: %s", e.Phase())
	}
	fp.items["YS-123"] = plane.Item{ID: "i1", ProjectID: "p1", State: plane.State{Name: "Done", Group: "completed"}, Labels: []plane.Label{{Name: "keep-staging"}}}
	sync()
	if e, _ := h.env("YS-123-login"); e.Phase() == Draining || !e.Pinned() {
		t.Fatalf("keep-staging did not pin: %s", e.Phase())
	}
}
