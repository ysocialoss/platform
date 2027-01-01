import { useCallback, useEffect, useRef, useState } from "react";
import { useLocation, useNavigate } from "react-router";
import { dmApi, dmError } from "./dm-api";
import type { LocalDevice } from "./dm-crypto";
import { forgetInvite, InviteCard } from "./invite-card";

export function InvitePage({ inviteId, device, onJoined }: { inviteId: string; device: LocalDevice; onJoined: () => void }) {
  const navigate = useNavigate();
  const location = useLocation();
  const [joining, setJoining] = useState(false);
  const [error, setError] = useState("");
  const busy = useRef(false);

  const join = useCallback(async () => {
    if (busy.current) return;
    busy.current = true;
    setJoining(true);
    setError("");
    try {
      const { conversationId } = await dmApi.joinInviteLink(inviteId, device);
      forgetInvite(inviteId);
      onJoined();
      void navigate(`/messages/${conversationId}`, { replace: true });
    } catch (reason) {
      forgetInvite(inviteId);
      setError(dmError(reason));
      setJoining(false);
      busy.current = false;
    }
  }, [inviteId, device, navigate, onJoined]);

  const requested = (location.state as { join?: boolean } | null)?.join === true;
  useEffect(() => {
    if (!requested) return;
    void navigate(location.pathname, { replace: true, state: null });
    // eslint-disable-next-line react-hooks/set-state-in-effect
    void join();
  }, [requested, join, navigate, location.pathname]);

  return (
    <div className="flex min-w-0 flex-1 flex-col items-center justify-center gap-3 p-6">
      <InviteCard key={error} inviteId={inviteId} onJoin={() => void join()} joining={joining} />
      {error && <p role="alert" className="text-sm text-destructive">{error}</p>}
    </div>
  );
}
