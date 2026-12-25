import { lazy, Suspense, useEffect, useState } from "react";
import { createPortal } from "react-dom";
import { useLocation } from "react-router";
import { OptionalBoundary } from "@/components/optional-boundary";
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

  useEffect(() => {
    if (!known || phase !== "countdown") return;
    const timer = window.setTimeout(
      () => void loadShow().catch(() => undefined),
      Math.random() * 60_000,
    );
    return () => window.clearTimeout(timer);
  }, [known, phase]);

  return (
    <>
      <OptionalBoundary>
        <Suspense fallback={null}>
          {opened && known && <RocketDialog />}
        </Suspense>
      </OptionalBoundary>
      <OptionalBoundary>
        <Suspense fallback={null}>
          {known && cast && <NewYearShow cast={cast} />}
        </Suspense>
      </OptionalBoundary>
    </>
  );
}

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
  const card = (
    <OptionalBoundary>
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
    </OptionalBoundary>
  );
  return room === "phone" ? createPortal(card, document.body) : card;
}
