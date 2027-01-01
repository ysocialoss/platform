package req

import (
	"context"
	"errors"
	"fmt"
	"sort"
	"strings"

	"github.com/ysocialoss/platform/deploy/staging-broker/internal/youtrack"
)

const (
	removedName = "Deleted ysocial request post"
	removedBody = "*The ysocial post behind this item was deleted. Its content was removed.*"
)

func (r *run) removals(ctx context.Context) error {
	var posts []string
	wanted := map[string]bool{}
	for post, e := range r.entries {
		if e.Outcome != imported {
			continue
		}
		posts = append(posts, post)
		wanted[post] = true
		if e.Parent != "" {
			wanted[e.Parent] = true
		}
	}
	if len(posts) == 0 {
		return nil
	}
	sort.Strings(posts)
	ids := make([]string, 0, len(wanted))
	for id := range wanted {
		ids = append(ids, id)
	}
	sort.Strings(ids)
	existing, err := r.Source.Existing(ctx, ids)
	if err != nil {
		return err
	}
	if missing := len(ids) - countExisting(ids, existing); missing > r.Config.DeleteLimit {
		return fmt.Errorf("%d posts are missing at once, more than the limit of %d: nothing was removed", missing, r.Config.DeleteLimit)
	}

	now := r.now().Unix()
	due := func(since int64) bool { return since != 0 && now-since >= int64(r.Config.Confirm.Seconds()) }
	var gone, orphaned []string
	changed := false
	for _, post := range posts {
		e := r.entries[post]
		before := e
		switch {
		case !existing[post]:
			if due(e.Missing) {
				gone = append(gone, post)
			} else if e.Missing == 0 {
				e.Missing = now
			}
		default:
			e.Missing = 0
			switch {
			case e.Parent == "" || existing[e.Parent]:
				e.ParentMissing = 0
			case due(e.ParentMissing):
				orphaned = append(orphaned, post)
			case e.ParentMissing == 0:
				e.ParentMissing = now
			}
		}
		if e != before {
			r.entries[post] = e
			changed = true
		}
	}
	if changed {
		if err := r.save(ctx); err != nil {
			return err
		}
	}
	if len(gone)+len(orphaned) == 0 {
		return nil
	}

	var failures []error
	for _, post := range gone {
		if err := r.remove(ctx, post); err != nil {
			failures = append(failures, fmt.Errorf("remove %s: %w", post, err))
		}
	}
	for _, post := range orphaned {
		if err := r.unquote(ctx, post); err != nil {
			failures = append(failures, fmt.Errorf("unquote %s: %w", post, err))
		}
	}
	return errors.Join(failures...)
}

func countExisting(ids []string, existing map[string]bool) int {
	n := 0
	for _, id := range ids {
		if existing[id] {
			n++
		}
	}
	return n
}

func (r *run) current(ctx context.Context, id string) (youtrack.Issue, bool, error) {
	if err := r.pace(ctx); err != nil {
		return youtrack.Issue{}, false, err
	}
	issue, err := r.Tracker.Issue(ctx, id)
	if errors.Is(err, youtrack.ErrNotFound) {
		return youtrack.Issue{}, false, nil
	}
	return issue, err == nil, err
}

func (r *run) remove(ctx context.Context, post string) error {
	e := r.entries[post]
	issue, found, err := r.current(ctx, e.Item)
	if err != nil {
		return err
	}
	triaged := found && !strings.EqualFold(issue.Stage(), r.Config.Intake)
	if found {
		if err := r.pace(ctx); err != nil {
			return err
		}
		if triaged {
			err = r.Tracker.Update(ctx, e.Item, removedName, removedBody)
		} else {
			err = r.Tracker.Delete(ctx, e.Item)
		}
		if err != nil && !errors.Is(err, youtrack.ErrNotFound) {
			return err
		}
	}
	r.entries[post] = entry{Outcome: deleted, Author: e.Author, Posted: e.Posted}
	r.Log.Info("request of a deleted post removed", "post", post, "item", e.Item, "triaged", triaged)
	return r.save(ctx)
}

func (r *run) unquote(ctx context.Context, post string) error {
	e := r.entries[post]
	issue, found, err := r.current(ctx, e.Item)
	if err != nil {
		return err
	}
	cleaned := quotedPattern.ReplaceAllString(issue.Description, "")
	switch {
	case cleaned != issue.Description:
		if err := r.pace(ctx); err != nil {
			return err
		}
		if err := r.Tracker.Update(ctx, e.Item, "", cleaned); err != nil && !errors.Is(err, youtrack.ErrNotFound) {
			return err
		}
		r.Log.Info("quote of a deleted post removed", "post", post, "item", e.Item)
	case found && (issue.Description == "" || strings.Contains(issue.Description, "\n>")):
		r.Log.Warn("quote of a deleted post could not be removed, check the item", "post", post, "item", e.Item)
	}
	e.Parent, e.ParentMissing = "", 0
	r.entries[post] = e
	return r.save(ctx)
}
