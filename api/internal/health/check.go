package health

import (
	"context"
	"log"
	"sync"
	"time"
)

type Status string

const (
	StatusOK          Status = "ok"
	StatusUnavailable Status = "unavailable"
)

type result struct {
	Status    Status    `json:"status"`
	CheckedAt time.Time `json:"checkedAt"`
	LatencyMs int64     `json:"latencyMs"`
}

// check caches the outcome of a probe, including failures, so that
// frequent polling cannot overload the dependency.
type check struct {
	name     string
	interval time.Duration
	timeout  time.Duration
	probe    func(context.Context) error

	mu      sync.Mutex
	cached  result
	expires time.Time
}

func (c *check) run() result {
	c.mu.Lock()
	defer c.mu.Unlock()

	if time.Now().Before(c.expires) {
		return c.cached
	}

	// A client that disconnects should not cause
	// a failure to be cached for everyone.
	ctx, cancel := context.WithTimeout(context.Background(), c.timeout)
	defer cancel()

	started := time.Now()
	status := StatusOK
	if err := c.probe(ctx); err != nil {
		log.Printf("health check %s: %v", c.name, err)
		status = StatusUnavailable
	}

	c.cached = result{
		Status:    status,
		CheckedAt: time.Now().UTC(),
		LatencyMs: time.Since(started).Milliseconds(),
	}
	c.expires = time.Now().Add(c.interval)
	return c.cached
}
