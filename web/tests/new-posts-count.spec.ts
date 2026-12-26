import { expect, test } from "@playwright/test";

test("the new posts button counts down as the new posts are seen", async ({
  page,
}) => {
  await page.addInitScript(() => {
    window.EventSource = class extends EventTarget {
      private readonly controller = new AbortController();

      constructor() {
        super();
        window.addEventListener(
          "test-live-event",
          (event) => {
            const { type, data } = (event as CustomEvent).detail;
            this.dispatchEvent(
              new MessageEvent(type, { data: JSON.stringify(data) }),
            );
          },
          { signal: this.controller.signal },
        );
      }
      close() {
        this.controller.abort();
      }
    } as unknown as typeof EventSource;
  });

  const author = {
    id: "88888888-8888-4888-8888-888888888888",
    handle: "feed_tester",
    displayName: "Feed tester",
    avatarUrl: null,
  };
  const posts = Array.from({ length: 22 }, (_, index) => ({
    id: `00000000-0000-4000-8000-${String(index).padStart(12, "0")}`,
    content: `Fixture post ${index}.`,
    author,
    parentId: null,
    createdAt: new Date(Date.UTC(2026, 0, 1, 0, 22 - index)).toISOString(),
    editedAt: null,
    editExpiresAt: new Date(Date.UTC(2026, 0, 1, 2)).toISOString(),
    likes: 0,
    liked: false,
    replies: 0,
    reposts: 0,
    reposted: false,
  }));
  const older = posts[20];
  const published = Array.from({ length: 4 }, (_, index) => ({
    ...posts[0],
    id: `00000000-0000-4000-8000-${String(100 + index).padStart(12, "0")}`,
    content: `New post ${index}.`,
    createdAt: new Date(Date.UTC(2026, 0, 1, 1, 4 - index)).toISOString(),
  }));
  let current = posts.slice(0, 20);

  await page.route("**/auth/me", (route) =>
    route.fulfill({ json: { authenticated: false } }),
  );
  await page.route("**/api/**", (route) => route.fulfill({ json: {} }));
  await page.route("**/api/posts", (route) =>
    route.fulfill({
      json: {
        posts: current,
        nextCursor: "next",
        serverNow: new Date().toISOString(),
      },
    }),
  );
  await page.route("**/api/posts?cursor=next", (route) =>
    route.fulfill({
      json: {
        posts: [older],
        nextCursor: null,
        serverNow: new Date().toISOString(),
      },
    }),
  );
  await page.route("**/api/posts/states?*", (route) => {
    const ids =
      new URL(route.request().url()).searchParams.get("ids")?.split(",") ?? [];
    return route.fulfill({
      json: {
        viewerId: null,
        posts: current.filter((post) => ids.includes(post.id)),
      },
    });
  });

  await page.goto("/");
  await expect(page.locator("article[id^='post-']").first()).toBeVisible();
  await page.waitForLoadState("networkidle");
  const showAtTop = (id: string) =>
    page.locator(`[data-feed-post="${id}"]`).evaluate((element) => {
      const scroller = element.closest(".content-scroll")!;
      scroller.scrollTop +=
        element.getBoundingClientRect().top -
        scroller.getBoundingClientRect().top -
        4;
    });
  const publish = (post: { id: string }) =>
    page.evaluate(
      (data) =>
        window.dispatchEvent(
          new CustomEvent("test-live-event", {
            detail: { type: "post", data },
          }),
        ),
      { id: post.id, parentId: null, authorId: author.id, topics: [] },
    );
  const button = page.getByRole("button", { name: /new posts?$/ });

  await showAtTop(posts[8].id);
  const [newest, ...earlier] = published;
  current = [...earlier, ...posts].slice(0, 20);
  await publish(earlier[0]);
  await expect(button).toHaveText("3 new posts");
  await showAtTop(posts[2].id);
  await expect(button).toHaveText("3 new posts");
  await showAtTop(earlier[2].id);
  await expect(button).toHaveText("2 new posts");
  await showAtTop(posts[5].id);
  await expect(button).toHaveText("2 new posts");

  current = [...published, ...posts].slice(0, 20);
  await publish(newest);
  await expect(button).toHaveText("3 new posts");
  await showAtTop(earlier[0].id);
  await expect(button).toHaveText("1 new post");
  await showAtTop(newest.id);
  await expect(button).toHaveCount(0);
});
