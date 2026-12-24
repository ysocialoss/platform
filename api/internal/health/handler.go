package health

import (
	"context"
	"net/http"
	"sync/atomic"
	"time"

	"github.com/gorilla/mux"

	"ysocial.cc/api/internal/respond"
)

type Pinger interface {
	Ping(ctx context.Context) error
}

type Health struct {
	database *check
	draining atomic.Bool
}

func New(database Pinger) *Health {
	return &Health{
		database: &check{
			name:     "database",
			interval: 15 * time.Second,
			timeout:  2 * time.Second,
			probe:    database.Ping,
		},
	}
}

func (h *Health) Register(router *mux.Router) {
	router.HandleFunc("/live", h.live).Methods(http.MethodGet)
	router.HandleFunc("/ready", h.ready).Methods(http.MethodGet)
}

// BeginDraining makes /ready fail, so that no new traffic is sent here during shutdown.
func (h *Health) BeginDraining() {
	h.draining.Store(true)
}

func (h *Health) live(w http.ResponseWriter, r *http.Request) {
	w.Header().Set("Cache-Control", "no-store")
	respond.JSON(w, http.StatusOK, map[string]Status{"status": StatusOK})
}

func (h *Health) ready(w http.ResponseWriter, r *http.Request) {
	w.Header().Set("Cache-Control", "no-store")

	database := h.database.run()
	// Checked last, because draining can begin while the probe runs.
	if h.draining.Load() {
		respond.JSON(w, http.StatusServiceUnavailable, map[string]string{"status": "draining"})
		return
	}

	code := http.StatusOK
	if database.Status != StatusOK {
		code = http.StatusServiceUnavailable
	}
	respond.JSON(w, code, map[string]any{
		"status": database.Status,
		"checks": map[string]result{"database": database},
	})
}
