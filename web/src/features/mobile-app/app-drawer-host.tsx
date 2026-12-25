import { lazy, Suspense, useEffect, useState } from "react";
import type { Session } from "@/lib/shared-types";
import {
  closeAppDrawer,
  hasSeenAppDrawer,
  openAppDrawer,
  PHONE_QUERY,
  shouldAutoOpen,
  useAppDrawerOpen,
} from "./app-drawer-store";

const AUTO_OPEN_DELAY_MS = 1200;
const BUSY_RETRY_MS = 2000;

const AppDrawer = lazy(() => import("./app-drawer"));

export function AppDrawerHost({ session, pathname }: { session: Session | null; pathname: string }) {
  const open = useAppDrawerOpen();
  const [wanted, setWanted] = useState(false);
  if (open && !wanted) setWanted(true);

  useEffect(() => closeAppDrawer, [pathname]);

  useEffect(() => {
    const due = () => shouldAutoOpen({
      phone: window.matchMedia(PHONE_QUERY).matches,
      seen: hasSeenAppDrawer(),
      pathname,
      session,
    });
    if (!due()) return;
    let timer = window.setTimeout(function attempt() {
      if (!due()) return;
      if (document.querySelector('[role="dialog"], [role="alertdialog"]')) {
        timer = window.setTimeout(attempt, BUSY_RETRY_MS);
        return;
      }
      openAppDrawer();
    }, AUTO_OPEN_DELAY_MS);
    return () => window.clearTimeout(timer);
  }, [session, pathname]);

  if (!wanted) return null;
  return (
    <Suspense fallback={null}>
      <AppDrawer open={open} />
    </Suspense>
  );
}
