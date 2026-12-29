import { expect, test, type Page } from "@playwright/test";
import { signInForFeed } from "./signed-in";

const rocket = { length: "long", shape: "hat", color: "pink", trail: "stars" };

async function newYear(page: Page, { left, invited = true }: { left: number; invited?: boolean }) {
  await signInForFeed(page);
  const start = Date.parse("2026-12-31T23:00:00Z") - left * 1000;
  const loaded = Date.now();
  let answers = 0;
  await page.route("**/api/celebrations", (route) =>
    route.fulfill({
      json: {
        now: new Date(start + Date.now() - loaded).toISOString(),
        newYear: {
          active: true,
          builder: left > 300,
          countdownFrom: "2026-12-31T22:00:00.000Z",
          midnight: "2026-12-31T23:00:00.000Z",
          until: "2027-01-01T23:00:00.000Z",
        },
      },
    }),
  );
  await page.route("**/api/new-year/rocket", (route) => route.fulfill({ json: { rocket: null, open: left > 300, invited } }));
  await page.route("**/api/new-year/invite", (route) => {
    answers++;
    return route.fulfill({ json: { invited: true } });
  });
  await page.route("**/api/new-year/show", (route) =>
    route.fulfill({ json: { own: { handle: "feed_viewer", rocket, explosion: "cat" }, others: [{ handle: "bob", rocket, explosion: "heart" }] } }),
  );
  await page.goto("/");
  return { answers: () => answers };
}

test("the invitation is answered once and leads to the builder", async ({ page }) => {
  const { answers } = await newYear(page, { left: 1800, invited: false });
  await page.getByRole("button", { name: "Start" }).click();
  await expect(page.getByRole("button", { name: "Save rocket" })).toBeVisible();
  await page.keyboard.press("Escape");
  await expect(page.getByRole("dialog")).toHaveCount(0);
  expect(answers()).toBe(1);
});

for (const [name, viewport] of Object.entries({ desktop: { width: 1440, height: 900 }, phone: { width: 390, height: 844 } }))
  test(`midnight turns the countdown into the show on ${name}`, async ({ page }) => {
    await page.setViewportSize(viewport);
    await newYear(page, { left: 8 });
    await expect(page.getByRole("timer")).toBeVisible();
    await expect(page.locator("body > [data-midnight]")).toHaveCount(name === "phone" ? 1 : 0);
    await expect(page.getByRole("button", { name: "Celebrate" })).toHaveCount(0);
    await page.getByRole("button", { name: "Celebrate" }).click({ timeout: 20_000 });
    await expect(page.getByRole("dialog", { name: "New Year's fireworks" })).toBeVisible();
    await page.keyboard.press("Escape");
    await expect(page.getByRole("dialog")).toHaveCount(0);
  });

test("the app stays up when the countdown cannot be loaded", async ({ page }) => {
  let blocked = 0;
  await page.route("**/new-year/countdown.tsx*", (route) => {
    blocked++;
    return route.abort();
  });
  await newYear(page, { left: 1800 });
  await expect.poll(() => blocked).toBeGreaterThan(0);
  await page.waitForTimeout(500);
  await expect(page.getByRole("timer")).toHaveCount(0);
  await expect(page.locator(".content-scroll").first()).toBeVisible();
});
