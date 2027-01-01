import { and, asc, eq, isNull, sql } from "drizzle-orm";
import { z } from "zod";
import { db } from "./db/index.ts";
import { dmConversations, dmInviteLinks, dmMembers, users } from "./db/schema.ts";
import { userSelection } from "./user-data.ts";

export const inviteLinkInput = {
  maxUses: z.number().int().min(1).max(1000).nullable(),
  expiresInSeconds: z.number().int().min(60).max(31_536_000).nullable(),
};
export const inviteAvatarLimit = 5;

export type InviteLinkState = "active" | "expired" | "used_up" | "unavailable";

export function inviteLinkState(
  link: { expiresAt: Date | null; maxUses: number | null; uses: number },
  creatorOwns: boolean,
  now = new Date(),
): InviteLinkState {
  if (!creatorOwns) return "unavailable";
  if (link.expiresAt && link.expiresAt <= now) return "expired";
  if (link.maxUses !== null && link.uses >= link.maxUses) return "used_up";
  return "active";
}

export function inviteGroupName(name: string | null, members: { displayName: string | null; handle: string }[]) {
  if (name) return name;
  return members.slice(0, 3).map((member) => member.displayName || member.handle).join(", ");
}

type Database = Pick<typeof db, "select">;

export async function readInviteLink(database: Database, linkId: string) {
  const [row] = await database.select({ link: dmInviteLinks, name: dmConversations.name })
    .from(dmInviteLinks).innerJoin(dmConversations, eq(dmConversations.id, dmInviteLinks.conversationId))
    .where(eq(dmInviteLinks.id, linkId));
  if (!row) return null;
  const members = await database.select({
    id: users.id, handle: users.handle, displayName: userSelection.displayName, avatarUrl: userSelection.avatarUrl,
    role: dmMembers.role, status: dmMembers.status,
  }).from(dmMembers).innerJoin(users, eq(users.id, dmMembers.userId))
    .where(and(eq(dmMembers.conversationId, row.link.conversationId), isNull(dmMembers.leftAt), isNull(users.bannedAt)))
    .orderBy(sql`${dmMembers.role} = 'owner' desc`, asc(dmMembers.joinedAt), asc(dmMembers.userId));
  const joined = members.filter((member) => member.status === "accepted");
  const creatorOwns = joined.some((member) => member.id === row.link.createdBy && member.role === "owner");
  return {
    link: row.link,
    name: inviteGroupName(row.name, joined),
    members: joined,
    state: inviteLinkState(row.link, creatorOwns),
  };
}
