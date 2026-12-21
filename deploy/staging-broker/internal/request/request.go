package request

import (
	"bytes"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"regexp"
	"time"

	"github.com/ysocialoss/platform/deploy/staging-broker/internal/slug"
)

const MaxSize = 16 << 10

var Folders = map[string]string{"api": "api", "web": "web", "admin": "web-admin"}

var Profiles = map[string]bool{"standard": true, "minimal": true, "bulk": true, "compliance": true}

var ttls = map[string]time.Duration{"3d": 72 * time.Hour, "7d": 168 * time.Hour, "14d": 336 * time.Hour}

type Image struct {
	Image string `json:"image"`
}

type Request struct {
	Version     int              `json:"version"`
	Kind        string           `json:"kind"`
	Slug        string           `json:"slug"`
	Services    map[string]Image `json:"services,omitempty"`
	Data        string           `json:"data,omitempty"`
	SeedProfile string           `json:"seedProfile,omitempty"`
	TTL         string           `json:"ttl,omitempty"`
}

func (r Request) Lifetime() time.Duration {
	return ttls[r.TTL]
}

func ImagePattern(registry string) *regexp.Regexp {
	return regexp.MustCompile(`^` + regexp.QuoteMeta(registry) + `/(api|web|web-admin)@sha256:[0-9a-f]{64}$`)
}

func Parse(data []byte, registry string) (Request, error) {
	var r Request
	if len(data) > MaxSize {
		return r, errors.New("request is too large")
	}
	decoder := json.NewDecoder(bytes.NewReader(data))
	decoder.DisallowUnknownFields()
	if err := decoder.Decode(&r); err != nil {
		return r, fmt.Errorf("request is not valid JSON: %w", err)
	}
	if _, err := decoder.Token(); err != io.EOF {
		return r, errors.New("request has trailing data")
	}
	return r, r.validate(ImagePattern(registry))
}

func (r Request) validate(images *regexp.Regexp) error {
	if r.Version != 1 {
		return errors.New("unknown request version")
	}
	if !slug.Valid(r.Slug) {
		return errors.New("invalid slug")
	}
	switch r.Kind {
	case "teardown":
		if len(r.Services) > 0 || r.Data != "" || r.SeedProfile != "" || r.TTL != "" {
			return errors.New("teardown requests carry only a slug")
		}
		return nil
	case "deploy":
	default:
		return errors.New("unknown request kind")
	}
	for service, image := range r.Services {
		folder, ok := Folders[service]
		if !ok {
			return fmt.Errorf("unknown service %q", service)
		}
		match := images.FindStringSubmatch(image.Image)
		if match == nil || match[1] != folder {
			return fmt.Errorf("image for %s is not a pinned %s image", service, folder)
		}
	}
	if r.Data != "keep" && r.Data != "reseed" {
		return errors.New("unknown data mode")
	}
	if !Profiles[r.SeedProfile] {
		return errors.New("unknown seed profile")
	}
	if _, ok := ttls[r.TTL]; !ok {
		return errors.New("unknown ttl")
	}
	return nil
}
