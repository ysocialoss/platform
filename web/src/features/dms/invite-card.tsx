import { useEffect, useState } from "react";
import { Link, useNavigate } from "react-router";
import { AvatarCircles } from "@/components/ui/avatar-circles";
import { Button } from "@/components/ui/button";
import { Skeleton } from "@/components/ui/skeleton";
import { cn } from "@/lib/utils";
import { dmApi, type GroupInvite } from "./dm-api";

const TTL_MS = 15_000;
const invites = new Map<string, { at: number; promise: Promise<GroupInvite> }>();

function loadInvite(id: string) {
  const hit = invites.get(id);
  if (hit && Date.now() - hit.at < TTL_MS) return hit.promise;
  const promise = dmApi.inviteLink(id, AbortSignal.timeout(10_000));
  invites.set(id, { at: Date.now(), promise });
  promise.catch(() => invites.delete(id));
  if (invites.size > 100) invites.delete(invites.keys().next().value!);
  return promise;
}

export function forgetInvite(id: string) {
  invites.delete(id);
}

const closed = { expired: "Invite expired", used_up: "Invite used up", unavailable: "Invite no longer valid" } as const;

export function InviteCard({ inviteId, signedOut = false, onJoin, joining = false, className }: {
  inviteId: string;
  signedOut?: boolean;
  onJoin?: () => void;
  joining?: boolean;
  className?: string;
}) {
  const navigate = useNavigate();
  const [state, setState] = useState<{ id: string; invite?: GroupInvite; failed?: boolean }>({ id: inviteId });
  useEffect(() => {
    let live = true;
    loadInvite(inviteId).then(
      (invite) => { if (live) setState({ id: inviteId, invite }); },
      () => { if (live) setState({ id: inviteId, failed: true }); },
    );
    return () => { live = false; };
  }, [inviteId]);
  const { invite, failed } = state.id === inviteId ? state : { invite: undefined, failed: false };
  const frame = cn("pointer-events-auto relative z-10 block w-full max-w-sm rounded-xl border bg-card p-3.5 text-left text-sm whitespace-normal text-card-foreground", className);

  if (!invite) {
    return failed ? (
      <div className={frame}><p className="font-semibold">{closed.unavailable}</p></div>
    ) : (
      <div className={cn(frame, "space-y-2.5")} aria-busy="true">
        <Skeleton className="h-4 w-36" />
        <Skeleton className="h-4 w-24" />
        <Skeleton className="h-9 w-full" />
      </div>
    );
  }

  const member = invite.conversationId !== null;
  const ended = !member && invite.state !== "active" ? closed[invite.state] : null;
  return (
    <div className={cn(frame, "space-y-2.5")} data-invite-state={member ? "member" : invite.state}>
      {invite.name !== null && (
        <div className="space-y-1.5">
          <div className="min-w-0">
            <p className="truncate font-semibold"><bdi>{invite.name}</bdi></p>
            <p className="text-xs text-muted-foreground">
              {invite.memberCount} {invite.memberCount === 1 ? "member" : "members"}
            </p>
          </div>
          <AvatarCircles
            people={invite.members.map((person) => ({ ...person, displayName: person.displayName || person.handle }))}
            extra={Math.max(0, invite.memberCount - invite.members.length)}
          />
        </div>
      )}
      {ended ? (
        <p className="font-medium text-muted-foreground">{ended}</p>
      ) : member ? (
        <Button type="button" variant="outline" className="w-full" onClick={() => void navigate(`/messages/${invite.conversationId}`)}>Open</Button>
      ) : signedOut ? (
        <Button className="w-full" render={<Link to="/login" />} nativeButton={false}>Join</Button>
      ) : (
        <Button type="button" className="w-full" disabled={joining}
          onClick={() => onJoin ? onJoin() : void navigate(`/messages/invite/${inviteId}`, { state: { join: true } })}>
          Join
        </Button>
      )}
    </div>
  );
}
