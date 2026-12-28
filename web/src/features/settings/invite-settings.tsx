import { useCallback, useEffect, useState } from "react";
import { Link } from "react-router";
import { Check, Copy, RotateCcw } from "lucide-react";
import { Button } from "@/components/ui/button";
import { ConfirmationDialog } from "@/components/ui/confirmation-dialog";
import { IconButton } from "@/components/ui/icon-button";
import { Skeleton } from "@/components/ui/skeleton";
import { api, errorMessage, type Referrals } from "@/lib/api";
import { writeClipboard } from "@/lib/clipboard";
import { SettingsGroup } from "./settings-group";

const inviteLink = (code: string) => `${window.location.origin}/invite/${code}`;

function LinkRow({ code, onReset }: { code: string; onReset: () => void }) {
  const [copied, setCopied] = useState(false);
  useEffect(() => {
    if (!copied) return;
    const timer = window.setTimeout(() => setCopied(false), 1500);
    return () => window.clearTimeout(timer);
  }, [copied]);
  return (
    <div className="flex items-center gap-2 px-4 py-3">
      <code className="flex h-8 min-w-0 flex-1 items-center rounded-md bg-muted px-2 text-xs select-all">
        <span className="truncate">{inviteLink(code)}</span>
      </code>
      <IconButton
        label={copied ? "Copied" : "Copy invite link"}
        size="icon-sm"
        onClick={() =>
          void writeClipboard(inviteLink(code)).then(
            () => setCopied(true),
            () => setCopied(false),
          )
        }
      >
        {copied ? <Check className="text-primary" /> : <Copy />}
      </IconButton>
      <IconButton label="Replace invite link" size="icon-sm" onClick={onReset}>
        <RotateCcw />
      </IconButton>
    </div>
  );
}

export function InviteSettings() {
  const [referrals, setReferrals] = useState<Referrals | null>(null);
  const [failed, setFailed] = useState(false);
  const [resetting, setResetting] = useState(false);
  const [resetError, setResetError] = useState("");
  const [attempt, setAttempt] = useState(0);
  const load = useCallback(() => {
    setFailed(false);
    setAttempt((value) => value + 1);
  }, []);

  useEffect(() => {
    const controller = new AbortController();
    api.referrals(controller.signal).then(
      (result) => {
        if (!controller.signal.aborted) setReferrals(result);
      },
      () => {
        if (!controller.signal.aborted) setFailed(true);
      },
    );
    return () => controller.abort();
  }, [attempt]);

  async function reset() {
    setResetError("");
    try {
      const { link } = await api.resetReferralLink();
      setReferrals((current) => current && { ...current, link });
      return true;
    } catch (reason) {
      setResetError(errorMessage(reason));
      return false;
    }
  }

  return (
    <SettingsGroup
      title="Invites"
      description="Share your link with as many people as you like. Everyone who joins through it shows up here."
    >
      {failed ? (
        <div className="flex items-center gap-3 px-4 py-3.5">
          <p className="min-w-0 flex-1 text-sm text-destructive">
            Could not load your invites.
          </p>
          <Button size="sm" variant="ghost" onClick={load}>
            Retry
          </Button>
        </div>
      ) : !referrals ? (
        <div className="px-4 py-3.5">
          <Skeleton className="h-9 w-full" />
        </div>
      ) : (
        <>
          <LinkRow
            code={referrals.link.code}
            onReset={() => {
              setResetError("");
              setResetting(true);
            }}
          />
          <p className="px-4 py-3 text-sm font-medium">
            {referrals.joined === 0
              ? "Nobody joined through your link yet"
              : referrals.joined === 1
                ? "1 person joined"
                : `${referrals.joined} people joined`}
          </p>
          {referrals.people.length > 0 && (
            <ul className="max-h-64 divide-y overflow-y-auto">
              {referrals.people.map((person) => (
                <li key={person.handle} className="flex items-center justify-between gap-3 px-4 py-3">
                  <Link to={`/@${person.handle}`} className="min-w-0 truncate text-sm underline-offset-4 hover:underline focus-visible:underline">
                    <span className="font-medium">{person.displayName || person.handle}</span>{" "}
                    <span className="text-muted-foreground">@{person.handle}</span>
                  </Link>
                  <time dateTime={person.joinedAt} className="shrink-0 text-xs text-muted-foreground">
                    {new Date(person.joinedAt).toLocaleDateString()}
                  </time>
                </li>
              ))}
            </ul>
          )}
        </>
      )}
      <ConfirmationDialog
        open={resetting}
        onOpenChange={setResetting}
        title="Replace your invite link?"
        description="You get a new link and the old one stops working. People who already joined stay in your list."
        confirmLabel="Replace link"
        onConfirm={reset}
        error={resetError}
      />
    </SettingsGroup>
  );
}
