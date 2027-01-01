package main

import (
	"context"
	"errors"
	"fmt"
	"log/slog"
	"net/http"
	"os"
	"os/signal"
	"strconv"
	"strings"
	"syscall"
	"time"

	"github.com/ysocialoss/platform/deploy/staging-broker/internal/broker"
	"github.com/ysocialoss/platform/deploy/staging-broker/internal/cosign"
	"github.com/ysocialoss/platform/deploy/staging-broker/internal/github"
	"github.com/ysocialoss/platform/deploy/staging-broker/internal/kube"
	"github.com/ysocialoss/platform/deploy/staging-broker/internal/req"
	"github.com/ysocialoss/platform/deploy/staging-broker/internal/youtrack"
	"github.com/ysocialoss/platform/deploy/staging-broker/internal/ysocial"
)

func env(key, fallback string) string {
	if v := os.Getenv(key); v != "" {
		return v
	}
	return fallback
}

func names(key, fallback string) []string {
	var out []string
	for _, name := range strings.Split(env(key, fallback), ",") {
		if name = strings.TrimSpace(name); name != "" {
			out = append(out, name)
		}
	}
	return out
}

func number(key string, fallback int) int {
	n, err := strconv.Atoi(env(key, strconv.Itoa(fallback)))
	if err != nil {
		fail("%s must be a number", key)
	}
	return n
}

func duration(key string, fallback time.Duration) time.Duration {
	d, err := time.ParseDuration(env(key, fallback.String()))
	if err != nil {
		fail("%s must be a duration", key)
	}
	return d
}

func secret(key string) string {
	path := os.Getenv(key)
	if path == "" {
		return ""
	}
	data, err := os.ReadFile(path)
	if err != nil {
		fail("%s: %v", key, err)
	}
	return strings.TrimSpace(string(data))
}

func fail(format string, args ...any) {
	fmt.Fprintf(os.Stderr, format+"\n", args...)
	os.Exit(1)
}

func main() {
	log := slog.New(slog.NewJSONHandler(os.Stdout, nil))
	client := &http.Client{Timeout: 60 * time.Second}
	repo := env("GITHUB_REPOSITORY", "ysocialoss/platform")
	api := env("GITHUB_API_URL", "https://api.github.com")

	var auth github.TokenSource
	if keyFile := os.Getenv("GITHUB_APP_KEY_FILE"); keyFile != "" {
		data, err := os.ReadFile(keyFile)
		if err != nil {
			fail("GITHUB_APP_KEY_FILE: %v", err)
		}
		key, err := github.ParseKey(data)
		if err != nil {
			fail("GITHUB_APP_KEY_FILE: %v", err)
		}
		auth = &github.AppToken{API: api, AppID: int64(number("GITHUB_APP_ID", 0)), InstallationID: int64(number("GITHUB_INSTALLATION_ID", 0)), Key: key, HTTP: client}
	} else if token := secret("GITHUB_TOKEN_FILE"); token != "" {
		auth = github.StaticToken(token)
	} else {
		fail("set GITHUB_APP_KEY_FILE or GITHUB_TOKEN_FILE")
	}

	cluster, err := kube.InCluster()
	if err != nil {
		fail("kubernetes: %v", err)
	}
	namespace := env("POD_NAMESPACE", "staging-system")
	hosts := broker.Hosts{Zone: env("STAGING_ZONE", "cns-preview.de"), Prefix: env("STAGING_PREFIX", "ys-")}
	b := &broker.Broker{
		Config: broker.Config{
			Repo:           repo,
			Registry:       env("REGISTRY", "ghcr.io/ysocialoss"),
			Namespace:      namespace,
			DeployWorkflow: "staging.yml",
			TeardownFile:   "staging-teardown.yml",
			BuildWorkflow:  "staging-build.yml",
			AllowFile:      env("ALLOW_LIST_FILE", "/etc/staging-broker/allowed-actors"),
			MaxTotal:       number("MAX_ENVIRONMENTS", 8),
			MaxAwake:       number("MAX_AWAKE", 3),
			MaxPerPerson:   number("MAX_PER_PERSON", 3),
			IdleAfter:      duration("IDLE_AFTER", 2*time.Hour),
			IntakeWindow:   duration("INTAKE_WINDOW", 3*time.Hour),
			DryRunDelete:   env("DRY_RUN_DELETE", "true") != "false",
			DeleteBudget:   number("DELETE_BUDGET", 3),
			DeleteWindow:   duration("DELETE_WINDOW", 10*time.Minute),
		},
		GitHub: &github.Client{API: api, Repo: repo, Owner: strings.Split(repo, "/")[0], Auth: auth, HTTP: client},
		Store:  &kube.Store{Client: cluster, Namespace: namespace, SecretNamespace: env("CREDENTIALS_NAMESPACE", "staging-credentials"), Label: "ysocial.dev/staging=env"},
		Verifier: cosign.Verifier{
			Binary:     env("COSIGN", "/usr/local/bin/cosign"),
			Identity:   "https://github.com/" + repo + "/.github/workflows/staging-build.yml@refs/heads/main",
			Issuer:     "https://token.actions.githubusercontent.com",
			Repository: repo,
			Timeout:    2 * time.Minute,
		},
		Prober: broker.HTTPProber{HTTP: &http.Client{Timeout: 5 * time.Second}, Targets: strings.Fields(env("PROBE_TARGETS",
			"http://ysocial-api.{namespace}.svc.cluster.local:3100/ready http://ysocial-web.{namespace}.svc.cluster.local:8080/"))},
		Log: log,
	}
	if url := os.Getenv("TRAEFIK_METRICS_URL"); url != "" {
		b.Activity = broker.TraefikMetrics{HTTP: &http.Client{Timeout: 10 * time.Second}, URL: url}
	}

	internal := http.NewServeMux()
	internal.HandleFunc("GET /livez", func(w http.ResponseWriter, _ *http.Request) { w.WriteHeader(http.StatusOK) })
	internal.HandleFunc("GET /readyz", func(w http.ResponseWriter, _ *http.Request) {
		if !b.Ready() {
			w.WriteHeader(http.StatusServiceUnavailable)
			return
		}
		w.WriteHeader(http.StatusOK)
	})
	var requests *req.Sync
	if base := os.Getenv("YOUTRACK_URL"); base != "" {
		tracker := &youtrack.Client{Base: base, Token: secret("YOUTRACK_TOKEN_FILE"), HTTP: client}
		project := env("YOUTRACK_PROJECT", "YSOCIAL")
		if public := strings.TrimRight(os.Getenv("YSOCIAL_URL"), "/"); public != "" {
			intake := env("YOUTRACK_INTAKE_STAGE", "Intake")
			requests = &req.Sync{
				Config: req.Config{
					Topic:   env("REQ_TOPIC", "req"),
					Project: project,
					Intake:  intake,
					Fields: []youtrack.Field{
						youtrack.Choice("Stage", "StateIssueCustomField", intake),
						youtrack.Choice("Is user request", "SingleEnumIssueCustomField", "yes"),
					},
					PublicURL:   public,
					AuthorLimit: number("REQ_AUTHOR_DAILY_LIMIT", 10),
					DeleteLimit: number("REQ_DELETE_LIMIT", 20),
					Settle:      16 * time.Minute,
					Interval:    duration("REQ_INTERVAL", 5*time.Minute),
					FullEvery:   time.Hour,
					Confirm:     30 * time.Minute,
					Pace:        time.Second,
				},
				Source:  &ysocial.Client{Base: public, HTTP: client},
				Tracker: tracker,
				Store:   &kube.State{Client: cluster, Namespace: namespace, Name: "staging-broker-intake"},
				Log:     log,
			}
		}
		b.Issues = &broker.IssueSync{
			API:      tracker,
			Project:  project,
			Testing:  env("YOUTRACK_TESTING_STAGE", "Test"),
			Parked:   names("YOUTRACK_SLEEP_STAGES", "Ready to merge,GDPR Review"),
			Progress: names("YOUTRACK_PROGRESS_STAGES", "In Progress,Code Review"),
			PinTag:   env("YOUTRACK_PIN_TAG", "keep-staging"),
			Portal:   "https://" + hosts.Portal(),
		}
	}

	servers := []*http.Server{
		{Addr: env("INTERNAL_ADDR", ":8080"), Handler: internal, ReadHeaderTimeout: 5 * time.Second},
		{Addr: env("PORTAL_ADDR", ":8081"), Handler: &broker.Portal{Broker: b, Hosts: hosts, Repo: repo}, ReadHeaderTimeout: 5 * time.Second, WriteTimeout: 10 * time.Minute},
	}
	ctx, stop := signal.NotifyContext(context.Background(), syscall.SIGTERM, syscall.SIGINT)
	defer stop()
	for _, server := range servers {
		go func() {
			if err := server.ListenAndServe(); err != nil && !errors.Is(err, http.ErrServerClosed) {
				log.Error("server stopped", "addr", server.Addr, "error", err)
				stop()
			}
		}()
	}
	log.Info("broker started", "namespace", namespace, "portal", hosts.Portal(), "dryRunDelete", b.Config.DryRunDelete, "youtrack", b.Issues != nil, "requests", requests != nil)
	if requests != nil {
		go requests.Run(ctx)
	}
	b.Run(ctx)
	shutdown, cancel := context.WithTimeout(context.Background(), 20*time.Second)
	defer cancel()
	for _, server := range servers {
		server.Shutdown(shutdown)
	}
	log.Info("broker stopped")
}
