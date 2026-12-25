import { expect, test, type Page } from "@playwright/test";

test.use({ storageState: { cookies: [], origins: [] } });

async function visitAsGuest(page: Page) {
  await page.route("**/auth/me", (route) => route.fulfill({ json: { authenticated: false } }));
  await page.route("**/api/**", (route) => route.fulfill({ json: {} }));
  await page.goto("/events");
}

const drawer = (page: Page) => page.getByRole("dialog", { name: "ysocial has an app" });

test.describe("on a phone", () => {
  test.use({ viewport: { width: 390, height: 844 }, hasTouch: true, isMobile: true });

  test("shows the app drawer once and reopens it from the header", async ({ page }) => {
    await visitAsGuest(page);
    await expect(drawer(page).getByRole("link", { name: "Get APK (Android)" })).toHaveAttribute("href", "/api/android/apk");
    await expect(drawer(page).getByRole("button", { name: "App Store Soon" })).toBeDisabled();
    await expect(drawer(page).getByRole("button", { name: "Google Play Soon" })).toBeDisabled();
    await drawer(page).getByRole("button", { name: "Dismiss" }).tap();
    await expect(drawer(page)).toHaveCount(0);

    await page.reload();
    await page.waitForTimeout(2500);
    await expect(drawer(page)).toHaveCount(0);

    await page.getByRole("button", { name: "Get the app", exact: true }).tap();
    await expect(drawer(page)).toBeVisible();
  });
});

test("desktop visitors get neither the drawer nor the header button", async ({ page }) => {
  await visitAsGuest(page);
  await page.waitForTimeout(2500);
  await expect(drawer(page)).toHaveCount(0);
  await expect(page.getByRole("button", { name: "Get the app", exact: true })).toHaveCount(0);
});
