import { useId } from "react";
import type { ShownStatus } from "@/lib/api";
import { cn } from "@/lib/utils";

export const statusLabels: Record<ShownStatus, string> = {
  online: "Online",
  mobile: "Online on mobile",
  idle: "Idle",
  dnd: "Do Not Disturb",
  offline: "Offline",
};

export function StatusIndicator({ status, className }: { status: ShownStatus; className?: string }) {
  const maskId = useId();
  const mask = `url(#${maskId})`;
  const color =
    status === "online" || status === "mobile"
      ? "text-green-500"
      : status === "idle"
        ? "text-amber-300"
        : status === "dnd"
          ? "text-[#b9484a]"
          : "text-zinc-400 dark:text-zinc-500";
  return (
    <svg aria-hidden="true" viewBox="0 0 10 10" className={cn("size-3 shrink-0", color, className)}>
      {status === "idle" ? (
        <>
          <mask id={maskId}>
            <rect width="10" height="10" fill="white" />
            <circle cx="7.6" cy="2.6" r="3.5" fill="black" />
          </mask>
          <circle cx="5" cy="5" r="5" fill="currentColor" mask={mask} />
        </>
      ) : status === "dnd" ? (
        <>
          <mask id={maskId}>
            <rect width="10" height="10" fill="white" />
            <rect x="1.9" y="3.9" width="6.2" height="2.2" rx="1.1" fill="black" />
          </mask>
          <circle cx="5" cy="5" r="5" fill="currentColor" mask={mask} />
        </>
      ) : status === "mobile" ? (
        <>
          <mask id={maskId}>
            <rect width="10" height="10" fill="white" />
            <rect x="3.3" y="1.9" width="3.4" height="4.9" rx="0.4" fill="black" />
            <circle cx="5" cy="8.05" r="0.6" fill="black" />
          </mask>
          <rect x="2.2" y="0.6" width="5.6" height="8.8" rx="1.3" fill="currentColor" mask={mask} />
        </>
      ) : status === "offline" ? (
        <circle cx="5" cy="5" r="3.7" fill="none" stroke="currentColor" strokeWidth="2.6" />
      ) : (
        <circle cx="5" cy="5" r="5" fill="currentColor" />
      )}
    </svg>
  );
}
