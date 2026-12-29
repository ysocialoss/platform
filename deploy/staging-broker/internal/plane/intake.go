package plane

import (
	"context"
	"errors"
	"net/http"
	"net/url"
	"strings"
)

const (
	StatusAccepted = 1
	pageSize       = "50"
	maxPages       = 400
	labelColor     = "#6f67ea"
)

type Project struct {
	ID         string `json:"id"`
	Identifier string `json:"identifier"`
	IntakeView bool   `json:"intake_view"`
}

type IntakeItem struct {
	IssueID string `json:"issue"`
	Status  int    `json:"status"`
	Detail  Detail `json:"issue_detail"`
}

type Detail struct {
	Name        string   `json:"name"`
	Description string   `json:"description_html"`
	Labels      []string `json:"labels"`
}

type WorkItemUpdate struct {
	Name        string   `json:"name,omitempty"`
	Description string   `json:"description_html,omitempty"`
	Labels      []string `json:"labels,omitempty"`
}

type label struct {
	ID   string `json:"id"`
	Name string `json:"name"`
}

func list[T any](ctx context.Context, c *Client, path string) ([]T, error) {
	var all []T
	cursor := ""
	for range maxPages {
		query := url.Values{"per_page": {pageSize}}
		if cursor != "" {
			query.Set("cursor", cursor)
		}
		var page struct {
			Results []T    `json:"results"`
			Next    string `json:"next_cursor"`
			More    bool   `json:"next_page_results"`
		}
		if err := c.call(ctx, http.MethodGet, path+"?"+query.Encode(), nil, &page); err != nil {
			return nil, err
		}
		if page.Results == nil {
			return nil, errors.New("plane list response has no results")
		}
		all = append(all, page.Results...)
		if !page.More {
			return all, nil
		}
		if page.Next == "" || page.Next == cursor {
			return nil, errors.New("plane pagination did not advance")
		}
		cursor = page.Next
	}
	return nil, errors.New("plane list has too many pages")
}

func (c *Client) project(id string) string {
	return c.ws() + "/projects/" + url.PathEscape(id)
}

func (c *Client) Project(ctx context.Context, identifier string) (Project, error) {
	projects, err := list[Project](ctx, c, c.ws()+"/projects/")
	if err != nil {
		return Project{}, err
	}
	for _, p := range projects {
		if strings.EqualFold(p.Identifier, identifier) {
			return p, nil
		}
	}
	return Project{}, errors.New("plane project " + identifier + " not found")
}

func (c *Client) IntakeItems(ctx context.Context, project string) ([]IntakeItem, error) {
	return list[IntakeItem](ctx, c, c.project(project)+"/intake-issues/")
}

func (c *Client) CreateIntakeItem(ctx context.Context, project, name, description string) (string, error) {
	in := map[string]any{"issue": map[string]string{"name": name, "description_html": description}}
	var out IntakeItem
	if err := c.call(ctx, http.MethodPost, c.project(project)+"/intake-issues/", in, &out); err != nil {
		return "", err
	}
	if out.IssueID == "" {
		return "", errors.New("plane created an intake item without an id")
	}
	return out.IssueID, nil
}

func (c *Client) DeleteIntakeItem(ctx context.Context, project, issue string) error {
	return c.call(ctx, http.MethodDelete, c.project(project)+"/intake-issues/"+url.PathEscape(issue)+"/", nil, nil)
}

func (c *Client) WorkItem(ctx context.Context, project, issue string) (Detail, error) {
	var out struct {
		Name        string `json:"name"`
		Description string `json:"description_html"`
	}
	err := c.call(ctx, http.MethodGet, c.project(project)+"/work-items/"+url.PathEscape(issue)+"/", nil, &out)
	return Detail{Name: out.Name, Description: out.Description}, err
}

func (c *Client) UpdateWorkItem(ctx context.Context, project, issue string, update WorkItemUpdate) error {
	return c.call(ctx, http.MethodPatch, c.project(project)+"/work-items/"+url.PathEscape(issue)+"/", update, nil)
}

func (c *Client) EnsureLabel(ctx context.Context, project, name string) (string, error) {
	path := c.project(project) + "/labels/"
	labels, err := list[label](ctx, c, path)
	if err != nil {
		return "", err
	}
	for _, l := range labels {
		if strings.EqualFold(l.Name, name) {
			return l.ID, nil
		}
	}
	var created label
	if err := c.call(ctx, http.MethodPost, path, map[string]string{"name": name, "color": labelColor}, &created); err != nil {
		return "", err
	}
	if created.ID == "" {
		return "", errors.New("plane created a label without an id")
	}
	return created.ID, nil
}
