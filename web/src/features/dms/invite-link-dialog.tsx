import { useState } from "react";
import { Button } from "@/components/ui/button";
import { Dialog, DialogContent, DialogTitle } from "@/components/ui/dialog";
import { Input } from "@/components/ui/input";
import { NativeSelect, NativeSelectOption } from "@/components/ui/native-select";
import { writeClipboard } from "@/lib/clipboard";
import { dmApi, dmError } from "./dm-api";
import type { LocalDevice } from "./dm-crypto";
import { inviteLifetimes, inviteUrl, inviteUseLimits } from "./invite-links";

const units = [[86_400, "day"], [3_600, "hour"], [60, "minute"]] as const;

function lifetimeLabel(seconds: number) {
  const [size, unit] = units.find(([size]) => seconds % size === 0) ?? [1, "second"];
  const count = seconds / size;
  return `${count} ${unit}${count === 1 ? "" : "s"}`;
}

export function InviteLinkDialog({ open, onOpenChange, conversationId, device }: {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  conversationId: string;
  device: LocalDevice;
}) {
  const [maxUses, setMaxUses] = useState("");
  const [lifetime, setLifetime] = useState("604800");
  const [link, setLink] = useState("");
  const [copied, setCopied] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");

  async function create() {
    setBusy(true);
    setError("");
    try {
      const { id } = await dmApi.createInviteLink(conversationId, maxUses ? Number(maxUses) : null, lifetime ? Number(lifetime) : null, device);
      setLink(inviteUrl(id));
      setCopied(false);
    } catch (reason) {
      setError(dmError(reason));
    } finally {
      setBusy(false);
    }
  }

  function change(next: boolean) {
    if (!next) {
      setLink("");
      setError("");
    }
    onOpenChange(next);
  }

  return (
    <Dialog open={open} onOpenChange={change}>
      <DialogContent className="gap-4 sm:max-w-sm">
        <DialogTitle>Invite link</DialogTitle>
        <form className="space-y-3" onSubmit={(event) => {
          event.preventDefault();
          void create();
        }}>
          <label className="flex items-center justify-between gap-3 text-sm">
            Uses
            <NativeSelect value={maxUses} onChange={(event) => { setMaxUses(event.target.value); setLink(""); }}>
              {inviteUseLimits.map((value) => (
                <NativeSelectOption key={value ?? ""} value={value ?? ""}>{value ?? "Unlimited"}</NativeSelectOption>
              ))}
            </NativeSelect>
          </label>
          <label className="flex items-center justify-between gap-3 text-sm">
            Expires after
            <NativeSelect value={lifetime} onChange={(event) => { setLifetime(event.target.value); setLink(""); }}>
              {inviteLifetimes.map((value) => (
                <NativeSelectOption key={value ?? ""} value={value ?? ""}>{value === null ? "Unlimited" : lifetimeLabel(value)}</NativeSelectOption>
              ))}
            </NativeSelect>
          </label>
          {link ? (
            <div className="flex gap-2">
              <Input readOnly value={link} aria-label="Invite link" onFocus={(event) => event.target.select()} />
              <Button type="button" onClick={() => void writeClipboard(link).then(() => setCopied(true), () => setError("Couldn't copy the link."))}>
                {copied ? "Copied" : "Copy"}
              </Button>
            </div>
          ) : (
            <Button type="submit" className="w-full" disabled={busy}>Create link</Button>
          )}
        </form>
        {error && <p role="alert" className="text-sm text-destructive">{error}</p>}
      </DialogContent>
    </Dialog>
  );
}
