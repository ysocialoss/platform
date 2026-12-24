package config

import (
	"errors"
	"fmt"
	"math"
	"os"
	"strconv"
	"time"
)

type Config struct {
	Port int

	DatabaseURL string
	// Per replica. Keep replicas * DatabasePoolMax below Postgres' max_connections.
	DatabasePoolMax          int
	DatabaseStatementTimeout time.Duration

	// How long to keep serving after a shutdown signal while /ready reports draining.
	ShutdownDrain time.Duration
	// How long in-flight requests then get to finish.
	ShutdownTimeout time.Duration
}

// Load reads the configuration from the environment and reports every invalid value at once.
func Load() (Config, error) {
	var errs []error
	integer := func(name string, fallback, low, high int) int {
		raw := os.Getenv(name)
		if raw == "" {
			return fallback
		}
		value, err := strconv.Atoi(raw)
		if err != nil || value < low || value > high {
			errs = append(errs, fmt.Errorf("%s must be a whole number from %d to %d", name, low, high))
		}
		return value
	}
	millis := func(name string, fallback, low, high int) time.Duration {
		return time.Duration(integer(name, fallback, low, high)) * time.Millisecond
	}

	cfg := Config{
		Port:                     integer("PORT", 3100, 1, 65535),
		DatabaseURL:              os.Getenv("DATABASE_URL"),
		DatabasePoolMax:          integer("DATABASE_POOL_MAX", 10, 1, 100),
		DatabaseStatementTimeout: millis("DATABASE_STATEMENT_TIMEOUT_MS", 30_000, 1000, math.MaxInt32),
		ShutdownDrain:            millis("SHUTDOWN_DRAIN_MS", 0, 0, 60_000),
		ShutdownTimeout:          millis("SHUTDOWN_TIMEOUT_MS", 20_000, 1000, math.MaxInt32),
	}
	if cfg.DatabaseURL == "" {
		errs = append(errs, errors.New("DATABASE_URL is not set"))
	}
	return cfg, errors.Join(errs...)
}
