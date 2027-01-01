import { GroupInviteLinks } from "@ysocialoss/shared";

export const inviteUseLimits = GroupInviteLinks.useLimits as (number | null)[];
export const inviteLifetimes = GroupInviteLinks.lifetimes as (number | null)[];

function ownHosts() {
  return [window.location.host, "ysocial.cc", "ysocial.cns-preview.de"];
}

export function inviteUrl(id: string) {
  return GroupInviteLinks.url(window.location.origin, id);
}

export function extractInvites(content: string): { text: string; inviteIds: string[] } {
  if (!content.includes("/messages/invite/")) return { text: content, inviteIds: [] };
  return GroupInviteLinks.extract(content, ownHosts()) as { text: string; inviteIds: string[] };
}
