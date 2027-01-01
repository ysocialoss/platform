package broker

import (
	"context"
	"errors"
	"fmt"
	"regexp"
	"slices"
	"sort"
	"strings"
	"sync"

	"github.com/ysocialoss/platform/deploy/staging-broker/internal/kube"
	"github.com/ysocialoss/platform/deploy/staging-broker/internal/youtrack"
)

type IssueAPI interface {
	Issue(ctx context.Context, id string) (youtrack.Issue, error)
	Comments(ctx context.Context, id string) ([]youtrack.Comment, error)
	AddComment(ctx context.Context, id, text string) error
	UpdateComment(ctx context.Context, id, comment, text string) error
}

type IssueSync struct {
	API      IssueAPI
	Project  string
	Testing  string
	Parked   []string
	Progress []string
	PinTag   string
	Portal   string

	mu       sync.Mutex
	reported map[string]string
	issues   map[string]youtrack.Issue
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

func (p *IssueSync) keys(texts ...string) []string {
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

func named(names []string, name string) bool {
	return slices.ContainsFunc(names, func(n string) bool { return strings.EqualFold(n, name) })
}

func (p *IssueSync) classify(issue youtrack.Issue) stage {
	name := strings.TrimSpace(issue.Stage())
	switch {
	case strings.EqualFold(name, p.Testing):
		return stageTesting
	case named(p.Parked, name):
		return stageReady
	case issue.Resolved != nil:
		return stageDone
	case named(p.Progress, name):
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
	if b.Issues == nil {
		return
	}
	b.KickIssues()
}

func (b *Broker) SyncIssues(ctx context.Context) error {
	if b.Issues == nil {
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
	var issues []youtrack.Issue
	var stages []stage
	pinned := false
	for _, key := range b.Issues.keys(texts...) {
		issue, err := b.Issues.API.Issue(ctx, key)
		if errors.Is(err, youtrack.ErrNotFound) {
			b.Log.Warn("youtrack issue not found", "slug", e.Slug(), "key", key)
			continue
		}
		if err != nil {
			return err
		}
		issue.IDReadable = key
		issues = append(issues, issue)
		stages = append(stages, b.Issues.classify(issue))
		pinned = pinned || issue.Tagged(b.Issues.PinTag)
	}
	b.Issues.remember(issues)
	before := fingerprint(e)
	phase := e.Phase()
	keys := make([]string, 0, len(issues))
	for _, issue := range issues {
		keys = append(keys, issue.IDReadable)
	}
	e.Set(annItems, strings.Join(keys, ","))
	if pinned {
		e.Set(annIssuePin, "true")
	} else {
		e.Set(annIssuePin, "")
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
			e.Drain(now, issueGrace, "its issues are done")
		}
		e.Set(annStage, string(current))
	}
	if fingerprint(e) != before {
		if err := b.save(ctx, e); err != nil {
			return err
		}
	}
	if e.Phase() != phase || current != previous {
		b.Log.Info("issue stage applied", "slug", e.Slug(), "stage", current, "phase", e.Phase())
	}
	b.Issues.Report(ctx, e)
	return nil
}

func (p *IssueSync) remember(issues []youtrack.Issue) {
	p.mu.Lock()
	defer p.mu.Unlock()
	if p.issues == nil {
		p.issues = map[string]youtrack.Issue{}
	}
	for _, issue := range issues {
		p.issues[issue.IDReadable] = issue
	}
}

func (p *IssueSync) issue(key string) (youtrack.Issue, bool) {
	p.mu.Lock()
	defer p.mu.Unlock()
	issue, ok := p.issues[key]
	return issue, ok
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

func (p *IssueSync) Report(ctx context.Context, e Env) {
	p.write(ctx, e, status(e))
}

func (p *IssueSync) Removed(ctx context.Context, e Env) {
	p.write(ctx, e, "removed")
}

func (p *IssueSync) write(ctx context.Context, e Env, word string) {
	for _, key := range e.Items() {
		if _, ok := p.issue(key); !ok {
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
		head := "Staging environment `" + e.Slug() + "`:"
		body := fmt.Sprintf("%s **%s**. [Open it in the portal](%s/#%s)", head, word, p.Portal, e.Slug())
		if err := p.upsert(ctx, key, head, body); err != nil {
			continue
		}
		p.mu.Lock()
		p.reported[marker] = word
		p.mu.Unlock()
	}
}

func (p *IssueSync) upsert(ctx context.Context, key, head, body string) error {
	comments, err := p.API.Comments(ctx, key)
	if err != nil {
		return err
	}
	for _, c := range comments {
		if c.Deleted || !strings.HasPrefix(c.Text, head) {
			continue
		}
		if c.Text == body {
			return nil
		}
		return p.API.UpdateComment(ctx, key, c.ID, body)
	}
	return p.API.AddComment(ctx, key, body)
}
