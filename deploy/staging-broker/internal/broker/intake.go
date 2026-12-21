package broker

import (
	"context"
	"errors"
	"fmt"
	"os"
	"sort"
	"strconv"
	"strings"

	"github.com/ysocialoss/platform/deploy/staging-broker/internal/github"
	"github.com/ysocialoss/platform/deploy/staging-broker/internal/kube"
	"github.com/ysocialoss/platform/deploy/staging-broker/internal/request"
	"github.com/ysocialoss/platform/deploy/staging-broker/internal/slug"
)

const (
	artifactName = "staging-request"
	artifactFile = "request.json"
	apkArtifact  = "staging-apk"
)

type rejection struct{ reason string }

func (r rejection) Error() string { return r.reason }

func reject(format string, args ...any) error {
	return rejection{fmt.Sprintf(format, args...)}
}

func (b *Broker) Intake(ctx context.Context) error {
	b.mu.Lock()
	b.init()
	b.mu.Unlock()
	now := b.Now()
	since := now.Add(-b.Config.IntakeWindow)
	deploys, err := b.GitHub.Runs(ctx, b.Config.DeployWorkflow, since)
	if err != nil {
		return err
	}
	teardowns, err := b.GitHub.Runs(ctx, b.Config.TeardownFile, since)
	if err != nil {
		return err
	}
	type item struct {
		run      github.Run
		teardown bool
	}
	var items []item
	for _, r := range deploys {
		items = append(items, item{r, false})
	}
	for _, r := range teardowns {
		items = append(items, item{r, true})
	}
	sort.Slice(items, func(i, j int) bool { return items[i].run.ID < items[j].run.ID })

	b.mu.Lock()
	for id, at := range b.seen {
		if at.Before(since) {
			delete(b.seen, id)
		}
	}
	b.mu.Unlock()

	latestTeardown := map[string]int64{}
	requests := map[int64]request.Request{}
	var failures []error
	for _, it := range items {
		if b.wasSeen(it.run.ID) {
			continue
		}
		req, err := b.load(ctx, it.run, it.teardown)
		if err != nil {
			var r rejection
			if errors.As(err, &r) {
				b.Log.Warn("request rejected", "run", it.run.ID, "actor", it.run.TriggeringActor.Login, "reason", r.reason)
				b.markSeen(it.run.ID)
				continue
			}
			failures = append(failures, fmt.Errorf("run %d: %w", it.run.ID, err))
			continue
		}
		requests[it.run.ID] = req
		if it.teardown && it.run.ID > latestTeardown[req.Slug] {
			latestTeardown[req.Slug] = it.run.ID
		}
	}

	for _, it := range items {
		req, ok := requests[it.run.ID]
		if !ok {
			continue
		}
		if !it.teardown && it.run.ID < latestTeardown[req.Slug] {
			b.markSeen(it.run.ID)
			continue
		}
		var err error
		if it.teardown {
			err = b.teardown(ctx, it.run, req)
		} else {
			err = b.deploy(ctx, it.run, req)
		}
		var r rejection
		switch {
		case err == nil:
			b.markSeen(it.run.ID)
		case errors.As(err, &r):
			b.Log.Warn("request rejected", "run", it.run.ID, "slug", req.Slug, "actor", it.run.TriggeringActor.Login, "reason", r.reason)
			b.markSeen(it.run.ID)
		default:
			failures = append(failures, fmt.Errorf("run %d: %w", it.run.ID, err))
		}
	}
	return errors.Join(failures...)
}

func (b *Broker) wasSeen(id int64) bool {
	b.mu.Lock()
	defer b.mu.Unlock()
	_, ok := b.seen[id]
	return ok
}

func (b *Broker) markSeen(id int64) {
	b.mu.Lock()
	defer b.mu.Unlock()
	b.seen[id] = b.Now()
}

func (b *Broker) load(ctx context.Context, run github.Run, teardown bool) (request.Request, error) {
	var none request.Request
	file := b.Config.DeployWorkflow
	if teardown {
		file = b.Config.TeardownFile
	}
	if run.Path != ".github/workflows/"+file || run.Event != "workflow_dispatch" || run.Status != "completed" || run.Conclusion != "success" {
		return none, reject("run is not a successful dispatch of %s", file)
	}
	actor := strings.ToLower(run.TriggeringActor.Login)
	if !b.allowed(actor) {
		return none, reject("%s is not on the dispatcher allow-list", run.TriggeringActor.Login)
	}
	if !teardown {
		if run.HeadBranch == "" || run.HeadBranch == "main" {
			return none, reject("main has no staging environment")
		}
		if !github.UsesWorkflow(run, b.Config.Repo, ".github/workflows/"+b.Config.BuildWorkflow, "refs/heads/main") {
			return none, reject("run did not use the build workflow from main")
		}
	}
	data, err := b.GitHub.Artifact(ctx, run.ID, artifactName, artifactFile, request.MaxSize)
	if errors.Is(err, github.ErrNotFound) {
		return none, reject("run has no request")
	}
	if err != nil {
		return none, err
	}
	req, err := request.Parse(data, b.Config.Registry)
	if err != nil {
		return none, reject("%v", err)
	}
	if teardown != (req.Kind == "teardown") {
		return none, reject("request kind does not match the workflow")
	}
	if !teardown && slug.FromBranch(run.HeadBranch) != req.Slug {
		return none, reject("slug %s does not belong to branch %s", req.Slug, run.HeadBranch)
	}
	return req, nil
}

func (b *Broker) teardown(ctx context.Context, run github.Run, req request.Request) error {
	p, err := b.Store.Get(ctx, Name(req.Slug))
	if errors.Is(err, kube.ErrNotFound) {
		return nil
	}
	if err != nil {
		return err
	}
	e := Env{P: p}
	if e.Int(annRun) > run.ID {
		return nil
	}
	b.Log.Info("teardown requested", "slug", req.Slug, "actor", run.TriggeringActor.Login, "run", run.ID)
	e.Drain(b.Now(), 0, "teardown by "+run.TriggeringActor.Login)
	e.Set(annRun, strconv.FormatInt(run.ID, 10))
	if err := b.save(ctx, e); err != nil {
		return err
	}
	b.notify(ctx, e)
	return nil
}

func (b *Broker) deploy(ctx context.Context, run github.Run, req request.Request) error {
	now := b.Now()
	owner := run.TriggeringActor.Login
	p, err := b.Store.Get(ctx, Name(req.Slug))
	exists := err == nil
	if err != nil && !errors.Is(err, kube.ErrNotFound) {
		return err
	}
	e := Env{P: p}
	if exists && e.Int(annRun) >= run.ID {
		return nil
	}
	if exists && e.Branch() != run.HeadBranch {
		return reject("slug %s already belongs to branch %s", req.Slug, e.Branch())
	}
	branch, err := b.GitHub.BranchExists(ctx, run.HeadBranch)
	if err != nil {
		return err
	}
	if !branch {
		return reject("branch %s no longer exists", run.HeadBranch)
	}
	for service, image := range req.Services {
		if err := b.Verifier.Verify(ctx, image.Image, run.HeadSHA); err != nil {
			return reject("%s: %v", service, err)
		}
	}
	envs, err := b.envs(ctx)
	if err != nil {
		return err
	}
	if !exists {
		if req.Services["api"].Image == "" || req.Services["web"].Image == "" {
			return reject("a new environment needs the api and web images")
		}
		if len(envs) >= b.Config.MaxTotal {
			return reject("all %d environments are in use", b.Config.MaxTotal)
		}
		mine := 0
		for _, other := range envs {
			if strings.EqualFold(other.Owner(), owner) {
				mine++
			}
		}
		if mine >= b.Config.MaxPerPerson {
			return reject("%s already has %d environments", owner, mine)
		}
		e = Env{P: kube.Provider{
			APIVersion: "fluxcd.controlplane.io/v1",
			Kind:       "ResourceSetInputProvider",
			Metadata: kube.Meta{
				Name:      Name(req.Slug),
				Namespace: b.Config.Namespace,
				Labels:    map[string]string{"ysocial.dev/staging": "env"},
			},
			Spec: kube.ProviderSpec{Type: "Static"},
		}}
		e.SetInput("slug", req.Slug)
		e.SetInput("branch", run.HeadBranch)
		e.SetInput("web", "")
		e.SetInput("api", "")
		e.SetInput("admin", "")
		e.SetInput("seedProfile", req.SeedProfile)
		e.SetInput("seedNonce", "1")
		e.SetTime(annCreated, now)
	}
	e.SetInput("sha", run.HeadSHA)
	e.SetInput("owner", owner)
	for service, image := range req.Services {
		e.SetInput(service, image.Image)
	}
	reseed := exists && req.Data == "reseed"
	if reseed {
		nonce, _ := strconv.Atoi(e.Input("seedNonce"))
		e.SetInput("seedNonce", strconv.Itoa(nonce+1))
		e.SetInput("seedProfile", req.SeedProfile)
	}
	if !exists || reseed {
		e.SetInput("seedImage", e.Input("api"))
	}
	e.Set(annOwner, owner)
	e.Set(annRun, strconv.FormatInt(run.ID, 10))
	if apk, err := b.GitHub.HasArtifact(ctx, run.ID, apkArtifact); err != nil {
		return err
	} else if apk {
		e.Set(annAPKRun, strconv.FormatInt(run.ID, 10))
	}
	e.Set(annDrainAt, "")
	e.Set(annDrainWhy, "")
	e.Set(annFailedOnce, "")
	e.SetTime(annDeployed, now)
	e.Set(annExpires, "")
	e.Extend(now, req.Lifetime())
	message := ""
	if !e.Awake() || !exists {
		if holders, ok := b.freeAwakeSlot(ctx, envs, req.Slug); !ok {
			message = "Deployed asleep: all awake slots are held by " + strings.Join(holders, ", ")
		}
	}
	e.Set(annMessage, message)
	if message == "" {
		serving := exists && e.Phase() == Awake
		e.SetPhase(Provisioning)
		if serving {
			e.SetInput("serving", "true")
		}
	} else {
		e.SetPhase(Asleep)
	}

	if !exists {
		labels := map[string]string{"ysocial.dev/staging": "credentials", "ysocial.dev/slug": req.Slug}
		if err := b.Store.PutSecret(ctx, Credentials(req.Slug), labels, newCredentials()); err != nil {
			return err
		}
		if err := b.Store.Create(ctx, e.P); err != nil {
			return err
		}
	} else {
		if reseed {
			values, err := b.Store.Secret(ctx, Credentials(req.Slug))
			if err != nil {
				return err
			}
			rotatePasswords(values)
			labels := map[string]string{"ysocial.dev/staging": "credentials", "ysocial.dev/slug": req.Slug}
			if err := b.Store.PutSecret(ctx, Credentials(req.Slug), labels, values); err != nil {
				return err
			}
		}
		if err := b.save(ctx, e); err != nil {
			return err
		}
	}
	b.Log.Info("environment deployed", "slug", req.Slug, "branch", run.HeadBranch, "sha", run.HeadSHA, "owner", owner, "run", run.ID, "new", !exists, "reseed", reseed)
	b.bind(ctx, e.Slug())
	return nil
}

func (b *Broker) allowed(actor string) bool {
	if b.Config.AllowFile == "" {
		return b.Config.Allowed[actor]
	}
	data, err := os.ReadFile(b.Config.AllowFile)
	if err != nil {
		b.Log.Error("allow-list unreadable", "error", err)
		return false
	}
	for _, line := range strings.Split(string(data), "\n") {
		line = strings.ToLower(strings.TrimSpace(line))
		if line != "" && !strings.HasPrefix(line, "#") && line == actor {
			return true
		}
	}
	return false
}
