import { useSyncExternalStore } from "react";
import type { Session } from "../../lib/shared-types";

export const APK_URL = "/api/android/apk";
export const SEEN_KEY = "ysocial:app-drawer-seen";
export const PHONE_QUERY = "(max-width: 767px) and (pointer: coarse)";
const QUIET_PATHS = /^\/(login|onboarding|invite|legal|staging|messages)\/?(.*)$/;

let open = false;
let seenWithoutStorage = false;
const listeners = new Set<() => void>();

function set(next: boolean) {
  open = next;
  listeners.forEach((listener) => listener());
}

const subscribe = (listener: () => void) => {
  listeners.add(listener);
  return () => listeners.delete(listener);
};

export const useAppDrawerOpen = () => useSyncExternalStore(subscribe, () => open, () => false);
export const isAppDrawerOpen = () => open;

export function hasSeenAppDrawer() {
  try {
    return seenWithoutStorage || localStorage.getItem(SEEN_KEY) !== null;
  } catch {
    return seenWithoutStorage;
  }
}

function markAppDrawerSeen() {
  try {
    localStorage.setItem(SEEN_KEY, "1");
  } catch {
    seenWithoutStorage = true;
  }
}

export function openAppDrawer() {
  markAppDrawerSeen();
  set(true);
}

export const closeAppDrawer = () => set(false);

export function shouldAutoOpen({ phone, seen, pathname, session }: {
  phone: boolean;
  seen: boolean;
  pathname: string;
  session: Session | null;
}) {
  if (!phone || seen || !session) return false;
  const quiet = QUIET_PATHS.exec(pathname);
  if (quiet && (quiet[1] !== "messages" || quiet[2])) return false;
  if (!session.authenticated) return true;
  return !session.needsOnboarding && session.termsCurrent !== false && !session.feedChoiceNeeded && !session.ban;
}
