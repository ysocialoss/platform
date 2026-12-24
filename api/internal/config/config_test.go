package config

import (
	"strings"
	"testing"
	"time"
)

func clearEnv(t *testing.T) {
	for _, name := range []string{
		"PORT", "DATABASE_URL", "DATABASE_POOL_MAX", "DATABASE_STATEMENT_TIMEOUT_MS",
		"SHUTDOWN_DRAIN_MS", "SHUTDOWN_TIMEOUT_MS",
	} {
		t.Setenv(name, "")
	}
}

func TestLoadDefaults(t *testing.T) {
	clearEnv(t)
	t.Setenv("DATABASE_URL", "postgres://localhost/test")

	got, err := Load()
	if err != nil {
		t.Fatal(err)
	}
	want := Config{
		Port:                     3100,
		DatabaseURL:              "postgres://localhost/test",
		DatabasePoolMax:          10,
		DatabaseStatementTimeout: 30 * time.Second,
		ShutdownTimeout:          20 * time.Second,
	}
	if got != want {
		t.Errorf("got %+v, want %+v", got, want)
	}
}

func TestLoadReportsEveryInvalidValue(t *testing.T) {
	clearEnv(t)
	t.Setenv("PORT", "abc")
	t.Setenv("DATABASE_POOL_MAX", "0")

	_, err := Load()
	if err == nil {
		t.Fatal("expected an error")
	}
	for _, name := range []string{"PORT", "DATABASE_POOL_MAX", "DATABASE_URL"} {
		if !strings.Contains(err.Error(), name) {
			t.Errorf("error does not mention %s: %v", name, err)
		}
	}
}
