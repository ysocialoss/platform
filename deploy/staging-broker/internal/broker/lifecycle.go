package broker

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"sort"
	"strconv"
	"strings"
	"time"

	"github.com/ysocialoss/platform/deploy/staging-broker/internal/github"
	"github.com/ysocialoss/platform/deploy/staging-broker/internal/kube"
)

var ErrUnknown = errors.New("unknown environment")

const sourceCheckEvery = 5 * time.Minute

func fingerprint(e Env) string {
	data, _ := json.Marshal(struct {
		A map[string]string
		I map[string]string
	}{e.P.Metadata.Annotations, e.P.Spec.DefaultValues})
	return string(data)
}

func (b *Broker) Lifecycle(ctx context.Context) error {
	b.mu.Lock()
	b.init()
	b.mu.Unlock()
	envs, err := b.envs(ctx)
	if err != nil {
		return err
	}
	var failures []error
	for _, e := range envs {
		before := fingerprint(e)
		phase := e.Phase()
		gone, err := b.advance(ctx, &e, envs)
		if err != nil {
			failures = append(failures, fmt.Errorf("%s: %w", e.Slug(), err))
			continue
		}
		if gone || fingerprint(e) == before {
			continue
		}
		if err := b.save(ctx, e); err != nil {
			if !errors.Is(err, kube.ErrConflict) {
				failures = append(failures, fmt.Errorf("%s: %w", e.Slug(), err))
			}
			continue
		}
		if e.Phase() != phase {
			b.Log.Info("phase changed", "slug", e.Slug(), "from", phase, "to", e.Phase(), "reason", e.Ann(annDrainWhy))
			b.notify(ctx, e)
		}
	}
	return errors.Join(failures...)
}

func (b *Broker) advance(ctx context.Context, e *Env, envs []Env) (bool, error) {
	now := b.Now()
	if e.Phase() == Draining {
		if now.Before(e.Time(annDrainAt)) {
			return false, nil
		}
		return b.remove(ctx, *e)
	}
	if created := e.Time(annCreated); !created.IsZero() && now.After(created.Add(maxLifetime)) {
		e.Drain(now, ttlGrace, "the 30 day limit was reached")
		return false, nil
	}
	if !e.Pinned() {
		if expires := e.Time(annExpires); !expires.IsZero() && now.After(expires) {
			e.Drain(now, ttlGrace, "its lifetime ran out")
			return false, nil
		}
		if err := b.checkSources(ctx, e, now); err != nil {
			return false, err
		}
		if e.Phase() == Draining {
			return false, nil
		}
	}
	switch e.Phase() {
	case Provisioning, Failed:
		if b.Prober.Ready(ctx, e.Slug()) {
			e.SetPhase(Awake)
			e.Set(annFailedOnce, "")
			e.Set(annMessage, "")
		} else if e.Phase() == Provisioning && now.Sub(e.Time(annDeployed)) > provisionWait {
			e.SetPhase(Failed)
			e.Set(annMessage, "The environment did not become healthy within 20 minutes")
		}
	case Awake:
		if now.Sub(lastUse(*e)) > b.Config.IdleAfter {
			e.SetPhase(Asleep)
			e.Set(annMessage, "")
		}
	}
	return false, nil
}

func (b *Broker) checkSources(ctx context.Context, e *Env, now time.Time) error {
	b.mu.Lock()
	last := b.checked[e.Slug()]
	b.mu.Unlock()
	if now.Sub(last) < sourceCheckEvery {
		return nil
	}
	exists, err := b.GitHub.BranchExists(ctx, e.Branch())
	if err != nil {
		return err
	}
	if !exists {
		e.Drain(now, branchGrace, "its branch was deleted")
	} else {
		prs, err := b.GitHub.PullRequests(ctx, e.Branch())
		if err != nil {
			return err
		}
		if pr, closed := latestPR(prs); pr != nil {
			e.Set(annPR, strconv.Itoa(pr.Number))
			if closed {
				reason := "its pull request was closed"
				if pr.MergedAt != nil {
					reason = "its pull request was merged"
				}
				e.Drain(now, prGrace, reason)
			}
		}
	}
	b.mu.Lock()
	b.checked[e.Slug()] = now
	b.mu.Unlock()
	return nil
}

func latestPR(prs []github.PullRequest) (*github.PullRequest, bool) {
	if len(prs) == 0 {
		return nil, false
	}
	sort.Slice(prs, func(i, j int) bool { return prs[i].Number > prs[j].Number })
	for i := range prs {
		if prs[i].State == "open" {
			return &prs[i], false
		}
	}
	return &prs[0], true
}

func (b *Broker) remove(ctx context.Context, e Env) (bool, error) {
	slug := e.Slug()
	if e.P.Metadata.Labels["ysocial.dev/staging"] != "env" || e.Owner() == "" {
		return false, nil
	}
	if b.Config.DryRunDelete {
		b.mu.Lock()
		logged := b.dryRun[slug]
		b.dryRun[slug] = true
		b.mu.Unlock()
		if !logged {
			b.Log.Warn("dry run: would delete environment", "slug", slug, "reason", e.Ann(annDrainWhy))
		}
		return false, nil
	}
	now := b.Now()
	b.mu.Lock()
	recent := b.deletions[:0]
	for _, t := range b.deletions {
		if now.Sub(t) < b.Config.DeleteWindow {
			recent = append(recent, t)
		}
	}
	b.deletions = recent
	if len(recent) >= b.Config.DeleteBudget {
		b.mu.Unlock()
		b.Log.Warn("deletion budget used up, retrying later", "slug", slug)
		return false, nil
	}
	b.deletions = append(b.deletions, now)
	b.mu.Unlock()
	if err := b.Store.Delete(ctx, e.P.Metadata.Name); err != nil {
		return false, err
	}
	if err := b.Store.DeleteSecret(ctx, Credentials(slug)); err != nil {
		b.Log.Error("credentials not deleted", "slug", slug, "error", err)
	}
	b.Log.Info("environment deleted", "slug", slug, "reason", e.Ann(annDrainWhy))
	b.mu.Lock()
	delete(b.checked, slug)
	delete(b.counters, slug)
	b.mu.Unlock()
	if b.Plane != nil {
		b.Plane.Removed(ctx, e)
	}
	return true, nil
}

func (b *Broker) freeAwakeSlot(ctx context.Context, envs []Env, slug string) ([]string, bool) {
	var awake []Env
	for _, other := range envs {
		if other.Slug() != slug && other.Awake() {
			awake = append(awake, other)
		}
	}
	if len(awake) < b.Config.MaxAwake {
		return nil, true
	}
	now := b.Now()
	for _, candidate := range byLastUse(awake) {
		if candidate.Phase() != Awake || now.Sub(lastUse(candidate)) < 30*time.Minute {
			continue
		}
		candidate.SetPhase(Asleep)
		candidate.Set(annMessage, "Put to sleep to make room for "+slug)
		if err := b.save(ctx, candidate); err != nil {
			b.Log.Error("could not free an awake slot", "slug", candidate.Slug(), "error", err)
			continue
		}
		b.Log.Info("slept to free a slot", "slug", candidate.Slug(), "for", slug)
		b.notify(ctx, candidate)
		return nil, true
	}
	holders := make([]string, 0, len(awake))
	for _, other := range awake {
		holders = append(holders, other.Slug()+" ("+other.Owner()+")")
	}
	return holders, false
}

func (b *Broker) mutate(ctx context.Context, slug string, fn func(e *Env, envs []Env) error) (Env, error) {
	for attempt := 0; attempt < 3; attempt++ {
		envs, err := b.envs(ctx)
		if err != nil {
			return Env{}, err
		}
		var target *Env
		for i := range envs {
			if envs[i].Slug() == slug {
				target = &envs[i]
			}
		}
		if target == nil {
			return Env{}, ErrUnknown
		}
		phase := target.Phase()
		if err := fn(target, envs); err != nil {
			return Env{}, err
		}
		err = b.save(ctx, *target)
		if errors.Is(err, kube.ErrConflict) {
			continue
		}
		if err != nil {
			return Env{}, err
		}
		if target.Phase() != phase {
			b.notify(ctx, *target)
		}
		return *target, nil
	}
	return Env{}, kube.ErrConflict
}

func (b *Broker) wake(ctx context.Context, e *Env, envs []Env) error {
	e.Rescue()
	if e.Awake() {
		return nil
	}
	if holders, ok := b.freeAwakeSlot(ctx, envs, e.Slug()); !ok {
		return fmt.Errorf("all awake slots are in use: %s", strings.Join(holders, ", "))
	}
	now := b.Now()
	e.SetPhase(Provisioning)
	e.SetTime(annDeployed, now)
	e.SetTime(annActivity, now)
	e.Set(annMessage, "")
	return nil
}

func (b *Broker) Wake(ctx context.Context, slug string) (Env, error) {
	return b.mutate(ctx, slug, func(e *Env, envs []Env) error { return b.wake(ctx, e, envs) })
}

func (b *Broker) Sleep(ctx context.Context, slug string) (Env, error) {
	return b.mutate(ctx, slug, func(e *Env, _ []Env) error {
		if e.Phase() != Draining {
			e.SetPhase(Asleep)
		}
		return nil
	})
}

func (b *Broker) Pin(ctx context.Context, slug string, pinned bool) (Env, error) {
	return b.mutate(ctx, slug, func(e *Env, _ []Env) error {
		if pinned {
			e.Set(annPinned, "true")
			e.Rescue()
		} else {
			e.Set(annPinned, "")
		}
		return nil
	})
}

func (b *Broker) ExtendTTL(ctx context.Context, slug string) (Env, error) {
	return b.mutate(ctx, slug, func(e *Env, _ []Env) error {
		base := e.Time(annExpires)
		if now := b.Now(); base.Before(now) {
			base = now
		}
		e.Extend(base, extendStep)
		return nil
	})
}

func (b *Broker) Teardown(ctx context.Context, slug, by string) (Env, error) {
	return b.mutate(ctx, slug, func(e *Env, _ []Env) error {
		e.Drain(b.Now(), 0, "teardown by "+by)
		return nil
	})
}

func (b *Broker) List(ctx context.Context) ([]Env, error) {
	envs, err := b.envs(ctx)
	sort.Slice(envs, func(i, j int) bool { return envs[i].Slug() < envs[j].Slug() })
	return envs, err
}

func (b *Broker) notify(ctx context.Context, e Env) {
	if b.Plane != nil {
		b.Plane.Report(ctx, e)
	}
}
