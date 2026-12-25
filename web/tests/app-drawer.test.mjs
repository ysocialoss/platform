import assert from "node:assert/strict";
import test from "node:test";
import {
  closeAppDrawer,
  hasSeenAppDrawer,
  isAppDrawerOpen,
  openAppDrawer,
  SEEN_KEY,
  shouldAutoOpen,
} from "../src/features/mobile-app/app-drawer-store.ts";

const guest = { authenticated: false };
const member = { authenticated: true, needsOnboarding: false, termsCurrent: true, feedChoiceNeeded: false, ban: null };
const visit = (change) => shouldAutoOpen({ phone: true, seen: false, pathname: "/", session: guest, ...change });

function storage(t, value) {
  const before = Object.getOwnPropertyDescriptor(globalThis, "localStorage");
  Object.defineProperty(globalThis, "localStorage", { configurable: true, value });
  t.after(() => {
    if (before) Object.defineProperty(globalThis, "localStorage", before);
    else delete globalThis.localStorage;
  });
}

test("opens on phones for guests and members who have not seen it", () => {
  assert.equal(visit({}), true);
  assert.equal(visit({ session: member }), true);
  assert.equal(visit({ pathname: "/messages" }), true);
});

test("stays closed on desktop, after it was seen and before the session loads", () => {
  assert.equal(visit({ phone: false }), false);
  assert.equal(visit({ seen: true }), false);
  assert.equal(visit({ session: null }), false);
});

test("stays out of sign-in, legal and open chat pages", () => {
  for (const pathname of ["/login", "/onboarding", "/invite/abc", "/legal/privacy", "/staging", "/messages/123"]) {
    assert.equal(visit({ pathname }), false, pathname);
  }
});

test("waits while an account step is pending", () => {
  for (const change of [{ needsOnboarding: true }, { termsCurrent: false }, { feedChoiceNeeded: true }, { ban: {} }]) {
    assert.equal(visit({ session: { ...member, ...change } }), false, JSON.stringify(change));
  }
});

test("opening remembers that this browser has seen it", (t) => {
  const entries = new Map();
  storage(t, { getItem: (key) => entries.get(key) ?? null, setItem: (key, value) => entries.set(key, value) });
  assert.equal(hasSeenAppDrawer(), false);
  openAppDrawer();
  assert.equal(isAppDrawerOpen(), true);
  closeAppDrawer();
  assert.equal(isAppDrawerOpen(), false);
  assert.equal(entries.get(SEEN_KEY), "1");
  assert.equal(hasSeenAppDrawer(), true);
});

test("remembers it for the visit when storage is blocked", (t) => {
  const blocked = () => { throw new Error("blocked"); };
  storage(t, { getItem: blocked, setItem: blocked });
  openAppDrawer();
  closeAppDrawer();
  assert.equal(hasSeenAppDrawer(), true);
});
