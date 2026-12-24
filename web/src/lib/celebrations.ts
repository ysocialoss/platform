import { useSyncExternalStore } from "react";
import { z } from "zod/mini";
import { sendRequest } from "@/lib/api";

const schema = z.object({
  anniversary: z._default(z.boolean(), false),
  christmasSeason: z._default(z.boolean(), false),
  christmasEve: z._default(z.boolean(), false),
  adventSeason: z._default(z.boolean(), false),
  giftSeason: z._default(z.boolean(), false),
  eveStarSince: z._default(z.number(), Infinity),
  branding: z._default(z.nullable(z.string()), null),
  hatSide: z._default(z.nullable(z.enum(["left", "right"])), null),
  newYear: z._default(z.nullable(z.object({
    active: z.boolean(),
    builder: z.boolean(),
    countdownFrom: z.iso.datetime(),
    midnight: z.iso.datetime(),
    until: z.iso.datetime(),
  })), null),
});

export type Celebrations = z.infer<typeof schema>;

const responseSchema = z.object({ ...schema.shape, now: z.iso.datetime(), nextChange: z.optional(z.iso.datetime()) });

const REFRESH_MS = 5 * 60_000;
const none: Celebrations = {
  anniversary: false,
  christmasSeason: false,
  christmasEve: false,
  adventSeason: false,
  giftSeason: false,
  eveStarSince: Infinity,
  branding: null,
  hatSide: null,
  newYear: null,
};

let current = none;
let clock: { server: number; local: number } | null = null;
const listeners = new Set<() => void>();
let timer: number | undefined;
let changeTimer: number | undefined;

export async function refreshCelebrations() {
  try {
    const asked = performance.now();
    const { now, nextChange, ...next } = await sendRequest("/api/celebrations", responseSchema);
    // The server read its clock about halfway through the request.
    clock = { server: Date.parse(now), local: (asked + performance.now()) / 2 };
    window.clearTimeout(changeTimer);
    const wait = nextChange ? Date.parse(nextChange) - serverNow() : Infinity;
    // A little spread keeps everyone from asking in the same instant.
    if (wait < REFRESH_MS) changeTimer = window.setTimeout(refreshCelebrations, Math.max(0, wait) + 100 + Math.random() * 1500);
    if (JSON.stringify(next) === JSON.stringify(current)) return;
    current = next;
    listeners.forEach((listener) => listener());
  } catch {
    return;
  }
}

const onVisible = () => {
  if (document.visibilityState === "visible") void refreshCelebrations();
};

function subscribe(listener: () => void) {
  listeners.add(listener);
  if (listeners.size === 1) {
    void refreshCelebrations();
    timer = window.setInterval(refreshCelebrations, REFRESH_MS);
    document.addEventListener("visibilitychange", onVisible);
  }
  return () => {
    listeners.delete(listener);
    if (listeners.size === 0) {
      window.clearInterval(timer);
      window.clearTimeout(changeTimer);
      document.removeEventListener("visibilitychange", onVisible);
    }
  };
}

export const serverNow = () => (clock ? clock.server + (performance.now() - clock.local) : 0);

export const useCelebrations = () => useSyncExternalStore(subscribe, () => current, () => none);
