import { lazy, Suspense, useEffect, useState } from "react";
import { useLocation } from "react-router";
import { useCelebrations } from "@/lib/celebrations";
import {
  loadRocket,
  openRocket,
  setNewYearViewer,
  useMidnight,
  useNewYearState,
} from "./store";
import { useRoom } from "./use-room";

const loadShow = () => import("./show");
const MidnightCard = lazy(() => import("./countdown"));
const RocketDialog = lazy(() => import("./rocket-dialog"));
const NewYearShow = lazy(loadShow);

const INVITE_AFTER_MS = 1500;

/** New Year's Eve in the app: the rocket builder, the show, and the countdown on phones. */
export function NewYear({ viewerId }: { viewerId: string | null }) {
  const { newYear } = useCelebrations();
  const { viewerId: current, mine, dialog, cast } = useNewYearState();
  const { pathname } = useLocation();
  const { phase } = useMidnight();
  const known = viewerId !== null && viewerId === current;
  const builder = newYear?.builder ?? false;
  const [opened, setOpened] = useState(false);
  if (dialog && !opened) setOpened(true);

  useEffect(() => setNewYearViewer(viewerId), [viewerId]);
  const wanted = known && newYear !== null;
  useEffect(() => {
    if (wanted) void loadRocket().catch(() => undefined);
  }, [wanted, builder]);

  const invite =
    known &&
    builder &&
    pathname === "/" &&
    mine !== null &&
    mine.open &&
    !mine.invited;
  useEffect(() => {
    if (!invite) return;
    const timer = window.setInterval(() => {
      // Waits for its turn when something else is open.
      if (
        document.hidden ||
        document.querySelector("[role=dialog], [role=alertdialog]")
      )
        return;
      window.clearInterval(timer);
      openRocket("invite");
    }, INVITE_AFTER_MS);
    return () => window.clearInterval(timer);
  }, [invite]);

  // Spread out, so not everyone fetches it at midnight.
  useEffect(() => {
    if (!known || phase !== "countdown") return;
    const timer = window.setTimeout(
      () => void loadShow().catch(() => undefined),
      Math.random() * 60_000,
    );
    return () => window.clearTimeout(timer);
  }, [known, phase]);

  return (
    <Suspense fallback={null}>
      {opened && known && <RocketDialog />}
      {known && cast && <NewYearShow cast={cast} />}
    </Suspense>
  );
}

/** The countdown where the sidebar has room for it, or floating over the feed on phones. */
export function Midnight({ place }: { place: "sidebar" | "feed" }) {
  const { newYear } = useCelebrations();
  const { viewerId } = useNewYearState();
  const { phase } = useMidnight();
  const room = useRoom();
  const [seen, setSeen] = useState(false);
  if (phase !== "off" && !seen) setSeen(true);
  if (
    !viewerId ||
    !newYear ||
    !seen ||
    (place === "feed") !== (room === "phone")
  )
    return null;
  return (
    <Suspense fallback={null}>
      <MidnightCard
        room={room}
        className={
          room === "phone"
            ? "fixed top-1/2 right-2 z-30 -mt-[75px]"
            : room === "narrow"
              ? "mx-auto mt-3 mb-2"
              : "mt-3"
        }
      />
    </Suspense>
  );
}
