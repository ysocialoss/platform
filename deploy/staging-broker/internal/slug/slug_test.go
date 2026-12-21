package slug

import "testing"

func TestFromBranchMatchesTheWorkflow(t *testing.T) {
	cases := []struct{ branch, slug string }{
		{"YS-123-login-rework", "ys-123-login-rework-3d1d"},
		{"feat/staging-seed", "feat-staging-seed-e600"},
		{"feat/for-you", "feat-for-you-bc0e"},
		{"fix/android-ci-flavors", "fix-android-ci-flav-9aad"},
		{"___", "branch-bf29"},
		{"Über/Größe", "ber-gr-e-f1b3"},
		{"a-very-long-branch-name-that-keeps-going", "a-very-long-branch-afa9"},
		{"release/2026.12--x", "release-2026-12-x-f89f"},
	}
	for _, c := range cases {
		got := FromBranch(c.branch)
		if got != c.slug {
			t.Errorf("FromBranch(%q) = %q, want %q", c.branch, got, c.slug)
		}
		if !Valid(got) {
			t.Errorf("FromBranch(%q) = %q is not a valid slug", c.branch, got)
		}
	}
}

func TestValid(t *testing.T) {
	for _, bad := range []string{"", "-abc", "ABC", "a_b", "abcdefghijklmnopqrstuvwxy", "a.b"} {
		if Valid(bad) {
			t.Errorf("Valid(%q) = true", bad)
		}
	}
}
