import assert from "node:assert/strict";
import test from "node:test";
import { createUnreadPosts, unreadAbove } from "../src/features/feed/unread-posts.ts";

const order = ["new1", "moved", "new2", "new3", "old"];
const unread = new Set(["new1", "new2", "new3"]);

test("reading below the new posts keeps them all", () => {
  assert.equal(unreadAbove("old", order, unread), unread);
});

test("a seen post and those below it no longer count", () => {
  assert.deepEqual([...unreadAbove("new2", order, unread)], ["new1"]);
});

test("a moved post leaves the new ones above it", () => {
  assert.deepEqual([...unreadAbove("moved", order, unread)], ["new1"]);
});

test("the newest post clears the count", () => {
  assert.equal(unreadAbove("new1", order, unread).size, 0);
});

test("a post outside the feed changes nothing", () => {
  assert.equal(unreadAbove("sending", order, unread), unread);
});

test("the store tells its listeners only about real changes", () => {
  const store = createUnreadPosts();
  let changes = 0;
  const stop = store.subscribe(() => changes++);
  store.clear();
  store.add(["new2", "new3"]);
  store.add(["new1"]);
  store.seen("old", order);
  assert.equal(changes, 2);
  store.seen("new2", order);
  assert.deepEqual([...store.get()], ["new1"]);
  store.clear();
  assert.equal(changes, 4);
  stop();
  store.add(["new1"]);
  assert.equal(changes, 4);
});
