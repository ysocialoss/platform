package cosign

import (
	"bytes"
	"context"
	"fmt"
	"os/exec"
	"strings"
	"time"
)

type Verifier struct {
	Binary     string
	Identity   string
	Issuer     string
	Repository string
	Timeout    time.Duration
}

func (v Verifier) Verify(ctx context.Context, image, sha string) error {
	ctx, cancel := context.WithTimeout(ctx, v.Timeout)
	defer cancel()
	cmd := exec.CommandContext(ctx, v.Binary, "verify",
		"--certificate-identity", v.Identity,
		"--certificate-oidc-issuer", v.Issuer,
		"--certificate-github-workflow-repository", v.Repository,
		"--certificate-github-workflow-sha", sha,
		"--output", "json",
		image)
	var stderr bytes.Buffer
	cmd.Stderr = &stderr
	if err := cmd.Run(); err != nil {
		message := strings.TrimSpace(stderr.String())
		if len(message) > 300 {
			message = message[:300]
		}
		return fmt.Errorf("signature check failed for %s: %v: %s", image, err, message)
	}
	return nil
}
