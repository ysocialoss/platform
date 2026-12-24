import { useSyncExternalStore } from "react";

/** How much space the right side of the page has: the full sidebar, the tight one, or none. */
export type Room = "wide" | "narrow" | "phone";

const queries = ["(min-width: 1024px)", "(min-width: 768px)"];

function subscribe(listener: () => void) {
  const lists = queries.map((query) => window.matchMedia(query));
  lists.forEach((list) => list.addEventListener("change", listener));
  return () =>
    lists.forEach((list) => list.removeEventListener("change", listener));
}

const read = (): Room =>
  window.matchMedia(queries[0]).matches
    ? "wide"
    : window.matchMedia(queries[1]).matches
      ? "narrow"
      : "phone";

export const useRoom = () =>
  useSyncExternalStore(subscribe, read, () => "wide" as const);
