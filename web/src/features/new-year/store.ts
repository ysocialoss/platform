import { useEffect, useState, useSyncExternalStore } from "react";
import { z } from "zod/mini";
import { sendRequest } from "@/lib/api";
import { serverNow, useCelebrations } from "@/lib/celebrations";
import { midnightAt, type Midnight } from "./midnight";

const rocketSchema = z.object({
  length: z.enum(["short", "medium", "long"]),
  shape: z.enum(["classic", "hat", "bottle", "bulb"]),
  color: z.enum(["gold", "green", "coral", "pink", "white", "forest"]),
  trail: z.enum(["sparks", "ribbon", "stars", "bubbles"]),
});
const mineSchema = z.object({
  rocket: z.nullable(rocketSchema),
  open: z.boolean(),
  invited: z.boolean(),
});
const showRocketSchema = z.object({
  handle: z.string(),
  rocket: rocketSchema,
  explosion: z.enum(["burst", "willow", "heart", "cat"]),
});
const castSchema = z.object({
  own: showRocketSchema,
  others: z.array(showRocketSchema),
});

export type Rocket = z.infer<typeof rocketSchema>;
export type ShowRocket = z.infer<typeof showRocketSchema>;
export type ShowCast = z.infer<typeof castSchema>;

type State = {
  viewerId: string | null;
  mine: z.infer<typeof mineSchema> | null;
  dialog: "invite" | "build" | null;
  cast: ShowCast | null;
};
const empty: State = { viewerId: null, mine: null, dialog: null, cast: null };
let state = empty;
const listeners = new Set<() => void>();

function set(next: Partial<State>) {
  state = { ...state, ...next };
  listeners.forEach((listener) => listener());
}

const subscribe = (listener: () => void) => {
  listeners.add(listener);
  return () => {
    listeners.delete(listener);
  };
};

export const useNewYearState = () =>
  useSyncExternalStore(
    subscribe,
    () => state,
    () => empty,
  );

/** Answers for someone who has signed out meanwhile are dropped. */
async function forViewer<T>(
  answer: Promise<T>,
  apply: (value: T) => Partial<State>,
) {
  const { viewerId } = state;
  const value = await answer;
  if (viewerId === state.viewerId) set(apply(value));
}

export function setNewYearViewer(viewerId: string | null) {
  if (viewerId !== state.viewerId) set({ ...empty, viewerId });
}

export const openRocket = (dialog: "invite" | "build") => set({ dialog });
export const loadRocket = () =>
  forViewer(sendRequest("/api/new-year/rocket", mineSchema), (mine) => ({
    mine,
  }));
export const saveRocket = (rocket: Rocket) =>
  forViewer(
    sendRequest("/api/new-year/rocket", mineSchema, "PUT", rocket),
    (mine) => ({ mine }),
  );
export const startShow = () =>
  forViewer(sendRequest("/api/new-year/show", castSchema), (cast) => ({
    cast,
  }));
export const endShow = () => set({ cast: null });

/** Closing either step answers the invitation, on all devices. */
export function answerInvite() {
  if (!state.mine || state.mine.invited) return;
  set({ mine: { ...state.mine, invited: true } });
  void sendRequest(
    "/api/new-year/invite",
    z.object({ invited: z.boolean() }),
    "POST",
  ).catch(() => undefined);
}

export function closeRocket() {
  answerInvite();
  set({ dialog: null });
}

const off: Midnight = { phase: "off", left: 0 };
// The server's clock is read again now and then, so no wait relies on an old one for long.
const LONGEST_WAIT = 30_000;

/** The countdown by the server's clock. Wakes up only when the second changes. */
export function useMidnight(): Midnight {
  const { newYear } = useCelebrations();
  const [value, setValue] = useState<Midnight>(() =>
    newYear ? midnightAt(newYear, serverNow()) : off,
  );
  useEffect(() => {
    let timer: number | undefined;
    const tick = () => {
      const { phase, left, next } = newYear
        ? midnightAt(newYear, serverNow())
        : { ...off, next: Infinity };
      setValue((old) =>
        old.phase === phase && old.left === left ? old : { phase, left },
      );
      if (next < Infinity)
        timer = window.setTimeout(tick, Math.min(LONGEST_WAIT, next + 4));
    };
    tick();
    // Timers are slowed down in background tabs.
    const onVisible = () => {
      window.clearTimeout(timer);
      tick();
    };
    document.addEventListener("visibilitychange", onVisible);
    return () => {
      window.clearTimeout(timer);
      document.removeEventListener("visibilitychange", onVisible);
    };
  }, [newYear]);
  return value;
}
