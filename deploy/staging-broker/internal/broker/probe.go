package broker

import (
	"bufio"
	"context"
	"fmt"
	"net/http"
	"strconv"
	"strings"
	"time"
)

type HTTPProber struct {
	HTTP    *http.Client
	Targets []string
}

func (p HTTPProber) Ready(ctx context.Context, slug string) bool {
	for _, target := range p.Targets {
		url := strings.ReplaceAll(target, "{namespace}", Namespace(slug))
		ctx, cancel := context.WithTimeout(ctx, 3*time.Second)
		req, err := http.NewRequestWithContext(ctx, http.MethodGet, url, nil)
		if err != nil {
			cancel()
			return false
		}
		res, err := p.HTTP.Do(req)
		cancel()
		if err != nil {
			return false
		}
		res.Body.Close()
		if res.StatusCode != http.StatusOK {
			return false
		}
	}
	return true
}

type TraefikMetrics struct {
	HTTP *http.Client
	URL  string
}

func (t TraefikMetrics) Counters(ctx context.Context) (map[string]float64, error) {
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, t.URL, nil)
	if err != nil {
		return nil, err
	}
	res, err := t.HTTP.Do(req)
	if err != nil {
		return nil, err
	}
	defer res.Body.Close()
	if res.StatusCode != http.StatusOK {
		return nil, fmt.Errorf("metrics returned %d", res.StatusCode)
	}
	return parseRequests(bufio.NewScanner(res.Body))
}

func parseRequests(scanner *bufio.Scanner) (map[string]float64, error) {
	const metric = "traefik_service_requests_total{"
	out := map[string]float64{}
	scanner.Buffer(make([]byte, 64<<10), 1<<20)
	for scanner.Scan() {
		line := scanner.Text()
		if !strings.HasPrefix(line, metric) {
			continue
		}
		end := strings.LastIndex(line, "}")
		if end < 0 {
			continue
		}
		service := label(line[len(metric):end], "service")
		value, err := strconv.ParseFloat(strings.Fields(line[end+1:])[0], 64)
		if err != nil || service == "" {
			continue
		}
		out[service] += value
	}
	return out, scanner.Err()
}

func label(labels, name string) string {
	for len(labels) > 0 {
		eq := strings.Index(labels, `="`)
		if eq < 0 {
			return ""
		}
		key := strings.TrimSpace(labels[:eq])
		rest := labels[eq+2:]
		var value strings.Builder
		i := 0
		for ; i < len(rest) && rest[i] != '"'; i++ {
			if rest[i] == '\\' && i+1 < len(rest) {
				i++
			}
			value.WriteByte(rest[i])
		}
		if key == name {
			return value.String()
		}
		if i+1 >= len(rest) {
			return ""
		}
		labels = strings.TrimPrefix(rest[i+1:], ",")
	}
	return ""
}
