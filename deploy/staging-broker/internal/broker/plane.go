package broker

import (
	"context"
	"errors"
	"fmt"
	"html"
	"regexp"
	"sort"
	"strings"
	"sync"

	"github.com/ysocialoss/platform/deploy/staging-broker/internal/kube"
	"github.com/ysocialoss/platform/deploy/staging-broker/internal/plane"
)

type PlaneAPI interface {
	Item(ctx context.Context, key string) (plane.Item, error)
	UpsertComment(ctx context.Context, item plane.Item, externalID, html string) error
}

type PlaneSync struct {
	API      PlaneAPI
	Project  string
	Testing  string
	Ready    string
	PinLabel string
	Portal   string

	mu       sync.Mutex
	reported map[string]string
	items    map[string]plane.Item
}

type stage string

const (
	stageNone     stage = "none"
	stageProgress stage = "progress"
	stageTesting  stage = "testing"
	stageReady    stage = "ready"
	stageDone     stage = "done"
)

var keyPattern = regexp.MustCompile(`\b[A-Z][A-Z0-9]{1,9}-\d+\b`)

func (p *PlaneSync) keys(texts ...string) []string {
	seen := map[string]bool{}
	var keys []string
	for _, text := range texts {
		for _, key := range keyPattern.FindAllString(strings.ToUpper(text), -1) {
			if p.Project != "" && !strings.HasPrefix(key, p.Project+"-") {
				continue
			}
			if !seen[key] {
				seen[key] = true
				keys = append(keys, key)
			}
		}
	}
	sort.Strings(keys)
	return keys
}

func (p *PlaneSync) classify(item plane.Item) stage {
	name := strings.ToLower(strings.TrimSpace(item.State.Name))
	switch {
	case name == strings.ToLower(p.Testing):
		return stageTesting
	case name == strings.ToLower(p.Ready):
		return stageReady
	case item.State.Group == "completed" || item.State.Group == "cancelled":
		return stageDone
	case item.State.Group == "started":
		return stageProgress
	}
	return stageNone
}

func aggregate(stages []stage) stage {
	if len(stages) == 0 {
		return stageNone
	}
	has := map[stage]bool{}
	for _, s := range stages {
		has[s] = true
	}
	switch {
	case has[stageTesting]:
		return stageTesting
	case has[stageProgress]:
		return stageProgress
	case has[stageReady]:
		return stageReady
	case has[stageNone]:
		return stageNone
	}
	return stageDone
}

func (b *Broker) bind(ctx context.Context, slug string) {
	if b.Plane == nil {
		return
	}
	b.KickPlane()
}

func (b *Broker) SyncPlane(ctx context.Context) error {
	if b.Plane == nil {
		return nil
	}
	envs, err := b.envs(ctx)
	if err != nil {
		return err
	}
	var failures []error
	for _, e := range envs {
		if err := b.syncEnv(ctx, e, envs); err != nil && !errors.Is(err, kube.ErrConflict) {
			failures = append(failures, fmt.Errorf("%s: %w", e.Slug(), err))
		}
	}
	return errors.Join(failures...)
}

func (b *Broker) syncEnv(ctx context.Context, e Env, envs []Env) error {
	texts := []string{e.Branch()}
	prs, err := b.GitHub.PullRequests(ctx, e.Branch())
	if err != nil {
		return err
	}
	for _, pr := range prs {
		texts = append(texts, pr.Title)
	}
	var items []plane.Item
	var stages []stage
	pinned := false
	for _, key := range b.Plane.keys(texts...) {
		item, err := b.Plane.API.Item(ctx, key)
		if errors.Is(err, plane.ErrNotFound) {
			b.Log.Warn("plane work item not found", "slug", e.Slug(), "key", key)
			continue
		}
		if err != nil {
			return err
		}
		item.Identifier = key
		items = append(items, item)
		stages = append(stages, b.Plane.classify(item))
		for _, label := range item.Labels {
			if strings.EqualFold(label.Name, b.Plane.PinLabel) {
				pinned = true
			}
		}
	}
	b.Plane.remember(items)
	before := fingerprint(e)
	phase := e.Phase()
	keys := make([]string, 0, len(items))
	for _, item := range items {
		keys = append(keys, item.Identifier)
	}
	e.Set(annItems, strings.Join(keys, ","))
	if pinned {
		e.Set(annPlanePin, "true")
	} else {
		e.Set(annPlanePin, "")
	}
	previous := stage(e.Ann(annStage))
	current := aggregate(stages)
	if current != previous {
		now := b.Now()
		switch {
		case current == stageTesting:
			if err := b.wake(ctx, &e, envs); err != nil {
				e.Set(annMessage, err.Error())
			}
			e.Extend(now, testingTTL)
		case current == stageReady, current == stageProgress && previous == stageTesting:
			if e.Phase() != Draining {
				e.SetPhase(Asleep)
			}
		case current == stageDone && !e.Pinned():
			e.Drain(now, planeGrace, "its work items are done")
		}
		e.Set(annStage, string(current))
	}
	if fingerprint(e) != before {
		if err := b.save(ctx, e); err != nil {
			return err
		}
	}
	if e.Phase() != phase || current != previous {
		b.Log.Info("plane stage applied", "slug", e.Slug(), "stage", current, "phase", e.Phase())
	}
	b.Plane.Report(ctx, e)
	return nil
}

func (p *PlaneSync) remember(items []plane.Item) {
	p.mu.Lock()
	defer p.mu.Unlock()
	if p.items == nil {
		p.items = map[string]plane.Item{}
	}
	for _, item := range items {
		p.items[item.Identifier] = item
	}
}

func (p *PlaneSync) item(key string) (plane.Item, bool) {
	p.mu.Lock()
	defer p.mu.Unlock()
	item, ok := p.items[key]
	return item, ok
}

func status(e Env) string {
	switch e.Phase() {
	case Provisioning:
		return "starting"
	case Awake:
		return "ready"
	case Asleep:
		return "asleep"
	case Draining:
		if strings.Contains(e.Ann(annDrainWhy), "lifetime") {
			return "TTL warning, draining"
		}
		return "draining"
	case Failed:
		return "failed"
	}
	return "unknown"
}

func (p *PlaneSync) Report(ctx context.Context, e Env) {
	p.write(ctx, e, status(e))
}

func (p *PlaneSync) Removed(ctx context.Context, e Env) {
	p.write(ctx, e, "removed")
}

func (p *PlaneSync) write(ctx context.Context, e Env, word string) {
	for _, key := range e.Items() {
		item, ok := p.item(key)
		if !ok {
			continue
		}
		marker := e.Slug() + "/" + key
		p.mu.Lock()
		if p.reported == nil {
			p.reported = map[string]string{}
		}
		same := p.reported[marker] == word
		p.mu.Unlock()
		if same {
			continue
		}
		body := fmt.Sprintf(`<p>Staging environment <code>%s</code>: <strong>%s</strong>. <a href="%s/#%s">Open it in the portal</a></p>`,
			html.EscapeString(e.Slug()), html.EscapeString(word), html.EscapeString(p.Portal), html.EscapeString(e.Slug()))
		if err := p.API.UpsertComment(ctx, item, "staging:"+e.Slug(), body); err != nil {
			continue
		}
		p.mu.Lock()
		p.reported[marker] = word
		p.mu.Unlock()
	}
}
