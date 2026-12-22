package broker

import (
	"bufio"
	"context"
	"fmt"
	"net"
	"net/http"
	"net/url"
	"sort"
	"strconv"
	"strings"
	"time"
)

type HTTPProber struct {
	HTTP    *http.Client
	Targets []string
}

func (p HTTPProber) Ready(ctx context.Context, e Env) bool {
	for _, target := range p.Targets {
		url := strings.ReplaceAll(target, "{namespace}", Namespace(e.Slug()))
		if skipped(url, e) {
			continue
		}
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

func skipped(target string, e Env) bool {
	u, err := url.Parse(target)
	if err != nil {
		return false
	}
	service := strings.TrimPrefix(strings.SplitN(u.Hostname(), ".", 2)[0], "ysocial-")
	return (service == "web" || service == "admin") && e.Input(service) == ""
}

type TraefikMetrics struct {
	HTTP   *http.Client
	URL    string
	Lookup func(ctx context.Context, host string) ([]string, error)
}

func (t TraefikMetrics) Counters(ctx context.Context) (map[string]float64, error) {
	target, err := url.Parse(t.URL)
	if err != nil {
		return nil, err
	}
	lookup := t.Lookup
	if lookup == nil {
		lookup = net.DefaultResolver.LookupHost
	}
	addresses, err := lookup(ctx, target.Hostname())
	if err != nil {
		return nil, err
	}
	sort.Strings(addresses)
	total := map[string]float64{}
	for _, address := range addresses {
		instance := *target
		instance.Host = net.JoinHostPort(address, target.Port())
		if target.Port() == "" {
			instance.Host = address
		}
		counters, err := t.scrape(ctx, instance.String())
		if err != nil {
			return nil, err
		}
		for service, value := range counters {
			total[service] += value
		}
	}
	return total, nil
}

func (t TraefikMetrics) scrape(ctx context.Context, target string) (map[string]float64, error) {
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, target, nil)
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
