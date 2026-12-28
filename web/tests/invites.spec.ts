import { expect, test, type Page } from "@playwright/test";

const viewer = {
  id: "11111111-1111-4111-8111-111111111111",
  handle: "viewer",
  displayName: "Viewer Vic",
  avatarUrl: null,
  pronouns: "",
  bannerUrl: null,
  bannerCrop: null,
};
const approved = {
  authenticated: true,
  needsOnboarding: false,
  onHold: false,
  ban: null,
  user: viewer,
  avatarUrl: null,
  suggestedHandle: viewer.handle,
};
const code = "AbCdEfGhIjKlMnOpQrStUv";

async function base(page: Page, session: unknown) {
  await page.route("**/api/**", (route) => route.fulfill({ json: {} }));
  await page.route("**/auth/me", (route) => route.fulfill({ json: session }));
  await page.route("**/api/domains", (route) => route.fulfill({ json: { domains: [], max: 10 } }));
  await page.route("**/api/connections", (route) => route.fulfill({ json: { providers: [] } }));
  await page.route("**/api/github", (route) => route.fulfill({ json: { configured: false, github: null } }));
  await page.route("**/api/notifications/push*", (route) =>
    route.fulfill({
      json: { publicKey: null, subscribed: false, promptDismissed: true, hideContent: false, mutedUntil: null, mutedForever: false },
    }),
  );
  await page.route("**/api/notifications/preferences", (route) => route.fulfill({ json: { mutedKinds: [] } }));
}

test("settings show the invite link, who joined, and replace the link", async ({ page }) => {
  await base(page, approved);
  await page.route("**/api/invites", (route) =>
    route.fulfill({
      json: {
        link: { code, createdAt: "2026-12-01T00:00:00.000Z" },
        joined: 2,
        people: [
          { handle: "newfriend", displayName: "New friend", joinedAt: "2026-12-03T00:00:00.000Z" },
          { handle: "other", displayName: "", joinedAt: "2026-12-02T00:00:00.000Z" },
        ],
      },
    }),
  );
  const resets: string[] = [];
  await page.route("**/api/invites/reset", (route) => {
    resets.push(route.request().method());
    return route.fulfill({ json: { link: { code: "QwErTyUiOpAsDfGhJkLzXc", createdAt: "2026-12-04T00:00:00.000Z" } } });
  });

  await page.goto("/settings/account");
  const dialog = page.getByRole("dialog", { name: "Account settings" });
  await expect(dialog.getByText(`/invite/${code}`)).toBeVisible();
  await expect(dialog.getByText("2 people joined")).toBeVisible();
  await expect(dialog.getByRole("link", { name: "New friend @newfriend" })).toHaveAttribute("href", "/@newfriend");

  await dialog.getByRole("button", { name: "Replace invite link" }).click();
  expect(resets).toEqual([]);
  await page.getByRole("button", { name: "Replace link" }).click();
  await expect(dialog.getByText("/invite/QwErTyUiOpAsDfGhJkLzXc")).toBeVisible();
  await expect(dialog.getByText(`/invite/${code}`)).toHaveCount(0);
  await expect(dialog.getByText("2 people joined")).toBeVisible();
  expect(resets).toEqual(["POST"]);
});

test("an invite link leads signed-out visitors to sign up with the code", async ({ page }) => {
  await base(page, { authenticated: false });
  await page.route(`**/api/invites/${code}`, (route) =>
    route.fulfill({ json: { valid: true, inviter: { handle: "viewer", displayName: "Viewer Vic" } } }),
  );
  await page.goto(`/invite/${code}`);
  await expect(page.getByRole("heading", { name: "Come on in" })).toBeVisible();
  await expect(page.getByText("@viewer invited you")).toBeVisible();
  await page.getByRole("button", { name: "Accept invite" }).click();
  await page.waitForURL((url) => url.pathname === "/login" && url.searchParams.get("from") === "invite");
  await expect(page.getByText("Invited by Viewer Vic")).toBeVisible();
  await expect(page.getByRole("heading", { name: "Come on in" })).toBeVisible();
  await expect(page.getByRole("link", { name: /Continue with CNS/ })).toHaveAttribute(
    "href",
    `/auth/login?invite=${code}`,
  );
});

test("an expired invite link explains what to do", async ({ page }) => {
  await base(page, { authenticated: false });
  await page.route(`**/api/invites/${code}`, (route) =>
    route.fulfill({ json: { valid: false, inviter: null } }),
  );
  await page.goto(`/invite/${code}`);
  await expect(page.getByRole("heading", { name: "This invite's gone" })).toBeVisible();
  await expect(page.getByRole("button", { name: "Accept invite" })).toHaveCount(0);
  await page.screenshot({ path: "/tmp/ysocial-review/08-invites/landing-invalid.png" });
});

test("members who open an invite link are told they already have an account", async ({ page }) => {
  await base(page, approved);
  await page.route(`**/api/invites/${code}`, (route) =>
    route.fulfill({ json: { valid: true, inviter: { handle: "viewer", displayName: "Viewer Vic" } } }),
  );
  await page.goto(`/invite/${code}`);
  await expect(page.getByRole("heading", { name: "You're already in" })).toBeVisible();
  await expect(page.getByRole("button", { name: "Accept invite" })).toHaveCount(0);
});

test("a held account sees why it's on hold", async ({ page }) => {
  await base(page, { ...approved, onHold: true });
  await page.goto("/");
  await expect(page.getByText("Your account is on hold.")).toBeVisible();
  await expect(page.getByRole("link", { name: "See why" })).toHaveAttribute("href", "/moderation");
});
