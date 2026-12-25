import { useEffect, useState } from "react";
import { Hourglass } from "lucide-react";
import { Drawer, DrawerClose, DrawerContent, DrawerDescription, DrawerTitle } from "@/components/ui/drawer";
import { APK_URL, closeAppDrawer } from "./app-drawer-store";
import "@/features/landing/sticker.css";
import "./app-drawer.css";

const echoLines = ["say why say why say why", "your feed your rules your feed", "say why say why say why"];
const stores = ["App Store", "Google Play"];

function PhoneArt() {
  return (
    <div className="app-drawer-art" aria-hidden="true">
      <div className="app-drawer-phone">
        <div className="app-drawer-screen" />
      </div>
    </div>
  );
}

export default function AppDrawer({ open }: { open: boolean }) {
  const [ready, setReady] = useState(false);
  useEffect(() => {
    const frame = requestAnimationFrame(() => setReady(true));
    return () => cancelAnimationFrame(frame);
  }, []);

  return (
    <Drawer open={ready && open} onOpenChange={(next) => { if (!next) closeAppDrawer(); }}>
      <DrawerContent className="app-drawer" overhang={<PhoneArt />}>
        <div className="app-drawer-stage" aria-hidden="true">
          <div className="app-drawer-echo">
            {echoLines.map((line, index) => <span key={index}>{line}</span>)}
          </div>
        </div>
        <div className="app-drawer-body">
          <DrawerTitle className="app-drawer-title">ysocial has an app</DrawerTitle>
          <DrawerDescription className="app-drawer-text">
            Android got an app! The app store will follow soon.
          </DrawerDescription>
          <div className="app-drawer-stores">
            {stores.map((store) => (
              <button key={store} type="button" className="app-drawer-store" disabled>
                <Hourglass aria-hidden="true" />
                <span>{store}<small>Soon</small></span>
              </button>
            ))}
          </div>
          <a href={APK_URL} className="sticker-button sticker-cut app-drawer-apk">
            <span className="app-drawer-android" aria-hidden="true" />
            Get APK (Android)
          </a>
          <DrawerClose className="app-drawer-dismiss">Dismiss</DrawerClose>
          <p className="app-drawer-legal">
            The Android robot is reproduced or modified from work created and shared by Google and used according to
            terms described in the Creative Commons 3.0 Attribution License. Android is a trademark of Google LLC.
          </p>
        </div>
      </DrawerContent>
    </Drawer>
  );
}
