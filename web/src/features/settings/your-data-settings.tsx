import { useCallback, useEffect, useState } from "react";
import { Link } from "react-router";
import { Download, LoaderCircle } from "lucide-react";
import { Button } from "@/components/ui/button";
import { buttonVariants } from "@/components/ui/button-variants";
import { ConfirmationDialog } from "@/components/ui/confirmation-dialog";
import { api, dataExportFileUrl, errorMessage, type DataExportState } from "@/lib/api";
import { SettingsGroup } from "./settings-group";

const pollMs = 30_000;
const dateTime = new Intl.DateTimeFormat(undefined, { dateStyle: "medium", timeStyle: "short" });
const formatDate = (value: string) => dateTime.format(new Date(value));

function formatSize(bytes: number) {
  const [value, unit] = bytes >= 1024 ** 3 ? [bytes / 1024 ** 3, "gigabyte"]
    : bytes >= 1024 ** 2 ? [bytes / 1024 ** 2, "megabyte"]
    : [Math.max(1, bytes / 1024), "kilobyte"];
  return new Intl.NumberFormat(undefined, { style: "unit", unit, maximumFractionDigits: 1 }).format(value);
}

function statusText(state: DataExportState) {
  if (!state.available) return "Exports aren't available right now. Contact us by email to get a copy of your data.";
  switch (state.status) {
    case "queued":
      return `We put exports together overnight. Yours should start around ${state.expectedAt ? formatDate(state.expectedAt) : "tonight"}. You can close this page and come back later.`;
    case "running":
      return "Your export is being put together right now.";
    case "failed":
      return "Your last export could not be created. Please request it again.";
    case "expired":
      return "Your last export is no longer available.";
    default:
      return null;
  }
}

export function YourDataSettings() {
  const [state, setState] = useState<DataExportState | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const [deleting, setDeleting] = useState(false);
  const [deleteError, setDeleteError] = useState("");

  const refresh = useCallback(async (signal?: AbortSignal) => {
    try {
      const next = await api.dataExport(signal);
      if (signal?.aborted) return;
      setState(next);
      setError("");
    } catch (reason) {
      if (!signal?.aborted) setError(errorMessage(reason));
    }
  }, []);

  useEffect(() => {
    const controller = new AbortController();
    void Promise.resolve().then(() => refresh(controller.signal));
    return () => controller.abort();
  }, [refresh]);

  const pending = state?.status === "queued" || state?.status === "running";
  useEffect(() => {
    if (!pending) return;
    const controller = new AbortController();
    const update = () => {
      if (!document.hidden) void refresh(controller.signal);
    };
    const timer = setInterval(update, pollMs);
    document.addEventListener("visibilitychange", update);
    return () => {
      controller.abort();
      clearInterval(timer);
      document.removeEventListener("visibilitychange", update);
    };
  }, [pending, refresh]);

  async function request() {
    setBusy(true);
    setError("");
    try {
      setState(await api.requestDataExport());
    } catch (reason) {
      setError(errorMessage(reason));
    } finally {
      setBusy(false);
    }
  }

  const ready = state?.download ?? null;
  async function remove() {
    if (!ready) return true;
    setDeleteError("");
    try {
      await api.deleteDataExport(ready.id);
    } catch (reason) {
      setDeleteError(errorMessage(reason));
      return false;
    }
    await refresh();
    return true;
  }

  const waiting = !pending && state?.nextRequestAt ? state.nextRequestAt : null;
  const text = state && statusText(state);
  return (
    <SettingsGroup
      title="Your data"
      description={<>Your rights under the GDPR. See the <Link to="/legal/privacy" className="underline underline-offset-4">privacy policy</Link>.</>}
    >
      <div className="px-4 py-3.5">
        <div className="flex items-center justify-between gap-4">
          <div className="min-w-0">
            <p className="text-sm font-medium">Get a copy of your data</p>
            <p className="mt-0.5 text-sm text-muted-foreground">
              A ZIP file with your profile, posts, images, voice notes, connections, settings, activity and moderation history.
              Message content stays end-to-end encrypted and can only be read on your devices.
            </p>
          </div>
          <Button
            size="sm"
            variant="outline"
            className="shrink-0"
            disabled={busy || pending || waiting !== null || !state?.available}
            onClick={() => void request()}
          >
            {(busy || state?.status === "running") && <LoaderCircle aria-hidden="true" className="animate-spin" />}
            {state?.status === "queued" ? "Requested" : state?.status === "running" ? "Preparing" : "Request export"}
          </Button>
        </div>
        <div aria-live="polite" className="text-sm text-muted-foreground">
          {text && <p className="mt-2">{text}</p>}
          {waiting && <p className="mt-2">You can request a new export from {formatDate(waiting)}.</p>}
        </div>
        {error && (
          <p role="alert" className="mt-2 text-sm text-destructive">
            {error}{" "}
            {!state && (
              <button type="button" className="underline underline-offset-4" onClick={() => void refresh()}>Try again</button>
            )}
          </p>
        )}
      </div>
      {ready && (
        <div className="space-y-3 px-4 py-3.5">
          <div className="flex items-center justify-between gap-4">
            <div className="min-w-0">
              <p className="text-sm font-medium">Your export from {formatDate(ready.readyAt)}</p>
              <p className="mt-0.5 text-sm text-muted-foreground">
                Available until {formatDate(ready.expiresAt)}. It contains personal data, so keep it safe.
              </p>
            </div>
            <ConfirmationDialog
              open={deleting}
              onOpenChange={(open) => {
                setDeleting(open);
                if (open) setDeleteError("");
              }}
              trigger={
                <button
                  type="button"
                  className="shrink-0 rounded-lg px-3 py-1.5 text-sm font-medium text-destructive hover:bg-destructive/10 focus-visible:ring-3 focus-visible:ring-ring/50 focus-visible:outline-none"
                >
                  Delete export
                </button>
              }
              title="Delete this export?"
              description="This removes the file from our servers. Your account and your content stay as they are."
              confirmLabel="Delete export"
              destructive
              error={deleteError}
              onConfirm={remove}
            />
          </div>
          <ul className="space-y-2">
            {ready.files.map(({ part, bytes }) => {
              const label = ready.files.length > 1 ? `Part ${part} of ${ready.files.length}` : "ZIP file";
              return (
                <li key={part} className="flex items-center justify-between gap-4 text-sm">
                  <span className="min-w-0">
                    <span>{label}</span> <span className="text-muted-foreground">({formatSize(bytes)})</span>
                  </span>
                  <a
                    href={dataExportFileUrl(ready.id, part)}
                    download
                    aria-label={ready.files.length > 1 ? `Download part ${part} of ${ready.files.length}` : "Download export"}
                    className={buttonVariants({ size: "sm" })}
                  >
                    <Download aria-hidden="true" />
                    Download
                  </a>
                </li>
              );
            })}
          </ul>
        </div>
      )}
      <Link to="/moderation" className="block px-4 py-3.5 hover:bg-muted/50">
        <p className="text-sm font-medium">Moderation notices</p>
        <p className="mt-0.5 text-sm text-muted-foreground">Decisions about your content, your appeals and the outcome of your reports.</p>
      </Link>
    </SettingsGroup>
  );
}
