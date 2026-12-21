package broker

import (
	"context"
	"time"
)

var trackedServices = []string{"ysocial-web", "ysocial-api", "ysocial-admin"}

func (b *Broker) WatchActivity(ctx context.Context) error {
	if b.Activity == nil {
		return nil
	}
	counters, err := b.Activity.Counters(ctx)
	if err != nil {
		return err
	}
	envs, err := b.envs(ctx)
	if err != nil {
		return err
	}
	now := b.Now()
	for _, e := range envs {
		total := 0.0
		for _, service := range trackedServices {
			total += counters[Namespace(e.Slug())+"-"+service+"-http@kubernetes"]
		}
		b.mu.Lock()
		previous, known := b.counters[e.Slug()]
		b.counters[e.Slug()] = total
		b.mu.Unlock()
		if !known || previous == total || !e.Awake() {
			continue
		}
		if now.Sub(e.Time(annActivity)) < 5*time.Minute {
			continue
		}
		e.SetTime(annActivity, now)
		if err := b.save(ctx, e); err != nil {
			b.Log.Warn("activity not recorded", "slug", e.Slug(), "error", err)
		}
	}
	return nil
}
