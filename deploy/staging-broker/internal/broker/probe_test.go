package broker

import (
	"bufio"
	"strings"
	"testing"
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
