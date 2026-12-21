package broker

import (
	"context"
	"io"
	"log/slog"
	"sync"
	"time"

	"github.com/ysocialoss/platform/deploy/staging-broker/internal/github"
	"github.com/ysocialoss/platform/deploy/staging-broker/internal/kube"
)

type GitHub interface {
	Runs(ctx context.Context, workflow string, since time.Time) ([]github.Run, error)
	Artifact(ctx context.Context, runID int64, name, file string, limit int64) ([]byte, error)
	ArtifactStream(ctx context.Context, runID int64, name string) (io.ReadCloser, error)
	HasArtifact(ctx context.Context, runID int64, name string) (bool, error)
	BranchExists(ctx context.Context, branch string) (bool, error)
	PullRequests(ctx context.Context, branch string) ([]github.PullRequest, error)
}

type Store interface {
	List(ctx context.Context) ([]kube.Provider, error)
	Get(ctx context.Context, name string) (kube.Provider, error)
	Create(ctx context.Context, p kube.Provider) error
	Update(ctx context.Context, p kube.Provider) error
	Delete(ctx context.Context, name string) error
	Secret(ctx context.Context, name string) (map[string]string, error)
	PutSecret(ctx context.Context, name string, labels, values map[string]string) error
	DeleteSecret(ctx context.Context, name string) error
}

type Verifier interface {
	Verify(ctx context.Context, image, sha string) error
}

type Prober interface {
	Ready(ctx context.Context, slug string) bool
}

type Activity interface {
	Counters(ctx context.Context) (map[string]float64, error)
}

type Config struct {
	Repo           string
	Registry       string
	Namespace      string
	Domain         string
	DeployWorkflow string
	TeardownFile   string
	BuildWorkflow  string
	Allowed        map[string]bool
	AllowFile      string
	MaxTotal       int
	MaxAwake       int
	MaxPerPerson   int
	IdleAfter      time.Duration
	IntakeWindow   time.Duration
	DryRunDelete   bool
	DeleteBudget   int
	DeleteWindow   time.Duration
}

type Broker struct {
	Config   Config
	GitHub   GitHub
	Store    Store
	Verifier Verifier
	Prober   Prober
	Activity Activity
	Plane    *PlaneSync
	Log      *slog.Logger
	Now      func() time.Time

	mu        sync.Mutex
	seen      map[int64]time.Time
	counters  map[string]float64
	deletions []time.Time
	dryRun    map[string]bool
	ready     bool
	kick      chan struct{}
	planeKick chan struct{}
	checked   map[string]time.Time
}

func (b *Broker) init() {
	if b.seen == nil {
		b.seen = map[int64]time.Time{}
		b.counters = map[string]float64{}
		b.dryRun = map[string]bool{}
		b.kick = make(chan struct{}, 1)
		b.planeKick = make(chan struct{}, 1)
		b.checked = map[string]time.Time{}
	}
	if b.Now == nil {
		b.Now = time.Now
	}
}

func (b *Broker) Ready() bool {
	b.mu.Lock()
	defer b.mu.Unlock()
	return b.ready
}

func (b *Broker) Kick() {
	b.mu.Lock()
	b.init()
	kick := b.kick
	b.mu.Unlock()
	select {
	case kick <- struct{}{}:
	default:
	}
}

func (b *Broker) KickPlane() {
	b.mu.Lock()
	b.init()
	kick := b.planeKick
	b.mu.Unlock()
	select {
	case kick <- struct{}{}:
	default:
	}
}

func (b *Broker) envs(ctx context.Context) ([]Env, error) {
	providers, err := b.Store.List(ctx)
	if err != nil {
		return nil, err
	}
	out := make([]Env, 0, len(providers))
	for _, p := range providers {
		if p.Metadata.Annotations[annOwner] == "" {
			continue
		}
		out = append(out, Env{P: p})
	}
	return out, nil
}

func (b *Broker) save(ctx context.Context, e Env) error {
	return b.Store.Update(ctx, e.P)
}

func (b *Broker) Run(ctx context.Context) {
	b.mu.Lock()
	b.init()
	kick, planeKick := b.kick, b.planeKick
	b.mu.Unlock()
	intake := time.NewTicker(30 * time.Second)
	minute := time.NewTicker(time.Minute)
	sweep := time.NewTicker(5 * time.Minute)
	defer intake.Stop()
	defer minute.Stop()
	defer sweep.Stop()
	b.cycle(ctx, true)
	for {
		select {
		case <-ctx.Done():
			return
		case <-intake.C:
			b.cycle(ctx, false)
		case <-kick:
			b.cycle(ctx, false)
		case <-minute.C:
			b.step(ctx, "activity", b.WatchActivity)
			b.step(ctx, "lifecycle", b.Lifecycle)
		case <-sweep.C:
			b.step(ctx, "plane", b.SyncPlane)
		case <-planeKick:
			b.step(ctx, "plane", b.SyncPlane)
		}
	}
}

func (b *Broker) cycle(ctx context.Context, startup bool) {
	ok := b.step(ctx, "intake", b.Intake)
	if startup {
		ok = b.step(ctx, "lifecycle", b.Lifecycle) && ok
		b.step(ctx, "plane", b.SyncPlane)
	}
	b.mu.Lock()
	b.ready = ok || b.ready
	b.mu.Unlock()
}

func (b *Broker) step(ctx context.Context, name string, fn func(context.Context) error) bool {
	ctx, cancel := context.WithTimeout(ctx, 4*time.Minute)
	defer cancel()
	if err := fn(ctx); err != nil {
		b.Log.Error("loop failed", "loop", name, "error", err)
		return false
	}
	return true
}
