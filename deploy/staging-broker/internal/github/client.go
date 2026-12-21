package github

import (
	"archive/zip"
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"strings"
	"time"
)

type Client struct {
	API   string
	Repo  string
	Auth  TokenSource
	HTTP  *http.Client
	Owner string
}

type User struct {
	Login string `json:"login"`
}

type ReferencedWorkflow struct {
	Path string `json:"path"`
	SHA  string `json:"sha"`
	Ref  string `json:"ref"`
}

type Run struct {
	ID                  int64                `json:"id"`
	Path                string               `json:"path"`
	Event               string               `json:"event"`
	Status              string               `json:"status"`
	Conclusion          string               `json:"conclusion"`
	HeadBranch          string               `json:"head_branch"`
	HeadSHA             string               `json:"head_sha"`
	CreatedAt           time.Time            `json:"created_at"`
	Actor               User                 `json:"actor"`
	TriggeringActor     User                 `json:"triggering_actor"`
	ReferencedWorkflows []ReferencedWorkflow `json:"referenced_workflows"`
}

type PullRequest struct {
	Number   int        `json:"number"`
	Title    string     `json:"title"`
	State    string     `json:"state"`
	MergedAt *time.Time `json:"merged_at"`
	ClosedAt *time.Time `json:"closed_at"`
}

var ErrNotFound = errors.New("not found")

func (c *Client) do(ctx context.Context, path string, out any) error {
	token, err := c.Auth.Token(ctx)
	if err != nil {
		return err
	}
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, c.API+path, nil)
	if err != nil {
		return err
	}
	req.Header.Set("Authorization", "Bearer "+token)
	req.Header.Set("Accept", "application/vnd.github+json")
	req.Header.Set("X-GitHub-Api-Version", "2022-11-28")
	res, err := c.HTTP.Do(req)
	if err != nil {
		return err
	}
	defer res.Body.Close()
	if res.StatusCode == http.StatusNotFound {
		return ErrNotFound
	}
	if res.StatusCode != http.StatusOK {
		return fmt.Errorf("GET %s returned %d", path, res.StatusCode)
	}
	if out == nil {
		return nil
	}
	return json.NewDecoder(io.LimitReader(res.Body, 8<<20)).Decode(out)
}

func (c *Client) Runs(ctx context.Context, workflow string, since time.Time) ([]Run, error) {
	query := url.Values{
		"status":   {"success"},
		"event":    {"workflow_dispatch"},
		"created":  {">=" + since.UTC().Format(time.RFC3339)},
		"per_page": {"50"},
	}
	var body struct {
		Runs []Run `json:"workflow_runs"`
	}
	err := c.do(ctx, fmt.Sprintf("/repos/%s/actions/workflows/%s/runs?%s", c.Repo, url.PathEscape(workflow), query.Encode()), &body)
	return body.Runs, err
}

func (c *Client) Run(ctx context.Context, id int64) (Run, error) {
	var run Run
	err := c.do(ctx, fmt.Sprintf("/repos/%s/actions/runs/%d", c.Repo, id), &run)
	return run, err
}

func (c *Client) Artifact(ctx context.Context, runID int64, name, file string, limit int64) ([]byte, error) {
	var list struct {
		Artifacts []struct {
			ID          int64  `json:"id"`
			Name        string `json:"name"`
			Expired     bool   `json:"expired"`
			SizeInBytes int64  `json:"size_in_bytes"`
		} `json:"artifacts"`
	}
	if err := c.do(ctx, fmt.Sprintf("/repos/%s/actions/runs/%d/artifacts?name=%s", c.Repo, runID, url.QueryEscape(name)), &list); err != nil {
		return nil, err
	}
	for _, artifact := range list.Artifacts {
		if artifact.Name != name || artifact.Expired {
			continue
		}
		if artifact.SizeInBytes > limit {
			return nil, fmt.Errorf("artifact %s is too large", name)
		}
		archive, err := c.download(ctx, fmt.Sprintf("/repos/%s/actions/artifacts/%d/zip", c.Repo, artifact.ID), limit)
		if err != nil {
			return nil, err
		}
		return extract(archive, file, limit)
	}
	return nil, ErrNotFound
}

func (c *Client) ArtifactStream(ctx context.Context, runID int64, name string) (io.ReadCloser, error) {
	var list struct {
		Artifacts []struct {
			ID      int64  `json:"id"`
			Name    string `json:"name"`
			Expired bool   `json:"expired"`
		} `json:"artifacts"`
	}
	if err := c.do(ctx, fmt.Sprintf("/repos/%s/actions/runs/%d/artifacts?name=%s", c.Repo, runID, url.QueryEscape(name)), &list); err != nil {
		return nil, err
	}
	for _, artifact := range list.Artifacts {
		if artifact.Name == name && !artifact.Expired {
			return c.open(ctx, fmt.Sprintf("/repos/%s/actions/artifacts/%d/zip", c.Repo, artifact.ID))
		}
	}
	return nil, ErrNotFound
}

func (c *Client) open(ctx context.Context, path string) (io.ReadCloser, error) {
	token, err := c.Auth.Token(ctx)
	if err != nil {
		return nil, err
	}
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, c.API+path, nil)
	if err != nil {
		return nil, err
	}
	req.Header.Set("Authorization", "Bearer "+token)
	req.Header.Set("Accept", "application/vnd.github+json")
	res, err := c.HTTP.Do(req)
	if err != nil {
		return nil, err
	}
	if res.StatusCode != http.StatusOK {
		res.Body.Close()
		return nil, fmt.Errorf("download returned %d", res.StatusCode)
	}
	return res.Body, nil
}

func (c *Client) download(ctx context.Context, path string, limit int64) ([]byte, error) {
	body, err := c.open(ctx, path)
	if err != nil {
		return nil, err
	}
	defer body.Close()
	data, err := io.ReadAll(io.LimitReader(body, limit+1))
	if err != nil {
		return nil, err
	}
	if int64(len(data)) > limit {
		return nil, errors.New("download is too large")
	}
	return data, nil
}

func extract(archive []byte, file string, limit int64) ([]byte, error) {
	reader, err := zip.NewReader(bytes.NewReader(archive), int64(len(archive)))
	if err != nil {
		return nil, err
	}
	if len(reader.File) != 1 || reader.File[0].Name != file {
		return nil, fmt.Errorf("artifact must hold exactly %s", file)
	}
	entry, err := reader.File[0].Open()
	if err != nil {
		return nil, err
	}
	defer entry.Close()
	data, err := io.ReadAll(io.LimitReader(entry, limit+1))
	if err != nil {
		return nil, err
	}
	if int64(len(data)) > limit {
		return nil, errors.New("artifact file is too large")
	}
	return data, nil
}

func (c *Client) BranchExists(ctx context.Context, branch string) (bool, error) {
	err := c.do(ctx, fmt.Sprintf("/repos/%s/branches/%s", c.Repo, url.PathEscape(branch)), nil)
	if errors.Is(err, ErrNotFound) {
		return false, nil
	}
	return err == nil, err
}

func (c *Client) PullRequests(ctx context.Context, branch string) ([]PullRequest, error) {
	query := url.Values{"head": {c.Owner + ":" + branch}, "state": {"all"}, "per_page": {"10"}}
	var prs []PullRequest
	err := c.do(ctx, fmt.Sprintf("/repos/%s/pulls?%s", c.Repo, query.Encode()), &prs)
	return prs, err
}

func UsesWorkflow(run Run, repo, file, ref string) bool {
	want := repo + "/" + file + "@"
	for _, w := range run.ReferencedWorkflows {
		if strings.HasPrefix(w.Path, want) && w.Ref == ref {
			return true
		}
	}
	return false
}

func (c *Client) HasArtifact(ctx context.Context, runID int64, name string) (bool, error) {
	var list struct {
		Artifacts []struct {
			Name    string `json:"name"`
			Expired bool   `json:"expired"`
		} `json:"artifacts"`
	}
	if err := c.do(ctx, fmt.Sprintf("/repos/%s/actions/runs/%d/artifacts?name=%s", c.Repo, runID, url.QueryEscape(name)), &list); err != nil {
		return false, err
	}
	for _, artifact := range list.Artifacts {
		if artifact.Name == name && !artifact.Expired {
			return true, nil
		}
	}
	return false, nil
}
