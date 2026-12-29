import { Download } from "lucide-react";
import { IconButton } from "@/components/ui/icon-button";
import { openAppDrawer } from "./app-drawer-store";

export function AppDownloadButton({ className }: { className?: string }) {
  return (
    <IconButton label="Get the app" className={className} onClick={openAppDrawer}>
      <Download aria-hidden="true" />
    </IconButton>
  );
}
