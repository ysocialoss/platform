import { and, eq, isNull, sql } from "drizzle-orm";
import type { db } from "./db/index.ts";
import { accountAlerts, moderationDecisions, users } from "./db/schema.ts";
import { publishAccountChange } from "./live-events.ts";
import { recordDecision } from "./moderation.ts";

type Transaction = Parameters<Parameters<typeof db.transaction>[0]>[0];

export async function holdAccount(tx: Transaction, userId: string, reason: string) {
  const [held] = await tx.update(users).set({ heldAt: new Date(), holdReason: reason })
    .where(and(eq(users.id, userId), eq(users.role, "user"), isNull(users.heldAt), isNull(users.bannedAt)))
    .returning({ id: users.id });
  if (!held) return false;
  await recordDecision(tx, {
    userId, action: "hold_account", targetType: "user", targetKey: userId, excerpt: reason,
    ground: {
      type: "terms", ref: "5.7",
      facts: `${reason} An automatic check put the account on hold until an admin has looked at it.`,
    },
    automatedDetection: true, automatedDecision: true,
  });
  return true;
}

export async function releaseAccount(tx: Transaction, userId: string) {
  const [released] = await tx.update(users).set({ heldAt: null, holdReason: null })
    .where(and(eq(users.id, userId), sql`${users.heldAt} is not null`))
    .returning({ id: users.id });
  await resolveAlerts(tx, userId);
  if (!released) return false;
  await tx.update(moderationDecisions).set({ reversedAt: sql`now()` })
    .where(and(eq(moderationDecisions.userId, userId), eq(moderationDecisions.action, "hold_account"), isNull(moderationDecisions.reversedAt)));
  await publishAccountChange(tx, userId);
  return true;
}

export async function resolveAlerts(tx: Transaction, userId: string) {
  const resolved = await tx.update(accountAlerts).set({ resolvedAt: new Date() })
    .where(and(eq(accountAlerts.userId, userId), isNull(accountAlerts.resolvedAt)))
    .returning({ id: accountAlerts.id });
  return resolved.length;
}
