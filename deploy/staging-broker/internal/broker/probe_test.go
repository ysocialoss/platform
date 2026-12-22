package broker

import (
	"bufio"
	"context"
	"fmt"
	"net/http"
	"net/http/httptest"
	"net/url"
	"strings"
	"testing"

	"github.com/ysocialoss/platform/deploy/staging-broker/internal/kube"
)

func TestParseRequests(t *testing.T) {
	metrics := `# HELP traefik_service_requests_total How many HTTP requests processed on a service.
traefik_service_requests_total{code="200",method="GET",protocol="http",service="ys-stg-a-1b2c-ysocial-web-http@kubernetes"} 41
traefik_service_requests_total{code="404",method="GET",protocol="http",service="ys-stg-a-1b2c-ysocial-web-http@kubernetes"} 1
traefik_service_requests_total{code="200",method="POST",protocol="http",service="ys-stg-a-1b2c-ysocial-api-http@kubernetes"} 7
traefik_service_requests_total{code="200",method="GET",protocol="http",service="ys-stg-a-1b2c-d-9f9f-ysocial-web-http@kubernetes"} 1000
traefik_entrypoint_requests_total{code="200",entrypoint="websecure"} 5
`
	got, err := parseRequests(bufio.NewScanner(strings.NewReader(metrics)))
	if err != nil {
		t.Fatal(err)
	}
	if got["ys-stg-a-1b2c-ysocial-web-http@kubernetes"] != 42 || got["ys-stg-a-1b2c-ysocial-api-http@kubernetes"] != 7 {
		t.Fatalf("unexpected counters %v", got)
	}
}

func TestLabel(t *testing.T) {
	if got := label(`code="200",xservice="no",service="yes\"x"`, "service"); got != `yes"x` {
		t.Fatalf("got %q", got)
	}
}

func TestTraefikMetricsSumsEveryInstance(t *testing.T) {
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, _ *http.Request) {
		fmt.Fprintln(w, `traefik_service_requests_total{code="200",method="GET",protocol="http",service="ys-stg-a-ysocial-web-http@kubernetes"} 4`)
	}))
	defer server.Close()
	base, _ := url.Parse(server.URL)
	metrics := TraefikMetrics{HTTP: server.Client(), URL: "http://traefik-metrics.staging-ingress:" + base.Port() + "/metrics",
		Lookup: func(_ context.Context, host string) ([]string, error) {
			if host != "traefik-metrics.staging-ingress" {
				t.Fatalf("looked up %q", host)
			}
			return []string{"127.0.0.1", "localhost"}, nil
		}}
	counters, err := metrics.Counters(context.Background())
	if err != nil {
		t.Fatal(err)
	}
	if got := counters["ys-stg-a-ysocial-web-http@kubernetes"]; got != 8 {
		t.Fatalf("summed %v", got)
	}
}

func TestProbeSkipsServicesThatAreNotDeployed(t *testing.T) {
	asked := map[string]int{}
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		asked[r.URL.Path]++
	}))
	defer server.Close()
	targets := []string{server.URL + "/api", "http://ysocial-web.{namespace}.svc.cluster.local:8080/"}
	prober := HTTPProber{HTTP: server.Client(), Targets: targets}
	e := Env{P: kube.Provider{Spec: kube.ProviderSpec{DefaultValues: map[string]string{"slug": "a", "web": ""}}}}
	if !prober.Ready(context.Background(), e) {
		t.Fatal("not ready although the only deployed service answered")
	}
	if asked["/api"] != 1 {
		t.Fatalf("asked %v", asked)
	}
}
