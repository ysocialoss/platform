package main

import (
	"context"
	"fmt"
	"log"
	"net/http"
	"os/signal"
	"syscall"
	"time"

	"github.com/joho/godotenv"

	"ysocial.cc/api/internal/config"
	"ysocial.cc/api/internal/database"
	"ysocial.cc/api/internal/health"
	"ysocial.cc/api/internal/server"
)

func main() {
	_ = godotenv.Load()

	if err := run(); err != nil {
		log.Fatal(err)
	}
}

func run() error {
	cfg, err := config.Load()
	if err != nil {
		return fmt.Errorf("invalid configuration:\n%w", err)
	}

	ctx, stop := signal.NotifyContext(context.Background(), syscall.SIGINT, syscall.SIGTERM)
	defer stop()

	// Database
	pool, err := database.Open(context.Background(), cfg)
	if err != nil {
		return fmt.Errorf("open database: %w", err)
	}

	database.TestMigrationsUnchanged()

	err = database.CheckConnection(ctx, pool)
	if err != nil {
		return fmt.Errorf("check database connection: %w", err)
	}

	err = database.MigrateAll(ctx, pool)
	if err != nil {
		return fmt.Errorf("apply migrations: %w", err)
	}

	healthChecks := health.New(pool)
	srv := &http.Server{
		Addr:              fmt.Sprintf(":%d", cfg.Port),
		Handler:           server.New(healthChecks),
		ReadHeaderTimeout: 10 * time.Second,
		// Longer than Caddy's 2 minute upstream keep-alive, so that Caddy
		// never reuses a connection this server is just closing.
		IdleTimeout: 150 * time.Second,
		// No ReadTimeout or WriteTimeout: they would cut off uploads and live streams.
	}

	failed := make(chan error, 1)
	go func() {
		log.Printf("Listening on %s", srv.Addr)
		failed <- srv.ListenAndServe()
	}()

	select {
	case err := <-failed:
		return fmt.Errorf("serve: %w", err)
	case <-ctx.Done():
	}
	stop() // A second signal now kills the process immediately.

	log.Print("Shutting down")
	healthChecks.BeginDraining()
	srv.SetKeepAlivesEnabled(false)
	time.Sleep(cfg.ShutdownDrain)

	shutdownCtx, cancel := context.WithTimeout(context.Background(), cfg.ShutdownTimeout)
	defer cancel()
	if err := srv.Shutdown(shutdownCtx); err != nil {
		// The pool stays open here
		// closing it would wait for the stuck requests.
		return fmt.Errorf("requests still running after %s: %w", cfg.ShutdownTimeout, err)
	}
	pool.Close()
	return nil
}
