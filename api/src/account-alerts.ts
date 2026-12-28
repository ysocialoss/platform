import { and, count, desc, eq, gt, isNull, ne } from "drizzle-orm";
import { holdAccount } from "./account-holds.ts";
import { db } from "./db/index.ts";
import { accountAlerts, posts, referrals, users, type accountAlertKinds } from "./db/schema.ts";

export type AlertKind = (typeof accountAlertKinds)[number];
export type Viewer = { id: string; role: string; newUntil: Date | null };

const dayMs = 24 * 60 * 60 * 1000;
export const holdThresholds = { newAccount: 3, established: 10 };
export const repeatedTextCount = 3;
export const referralBurstCount = 10;
const minimumRepeatedLength = 20;

export const isNewAccount = (viewer: Pick<Viewer, "newUntil">, now = Date.now()) =>
  viewer.newUntil !== null && viewer.newUntil.getTime() > now;

export const comparableText = (text: string) =>
  text.normalize("NFKC").toLowerCase().replace(/@[a-z0-9_]+/g, " ").replace(/\s+/g, " ").trim();

export async function raiseAlert(userId: string, kind: AlertKind, detail: string) {
  try {
    await db.transaction(async (tx) => {
      const [user] = await tx.select({
        role: users.role, newUntil: users.newUntil, heldAt: users.heldAt, bannedAt: users.bannedAt,
      }).from(users).where(eq(users.id, userId)).for("update");
      if (!user || user.role !== "user" || user.heldAt || user.bannedAt) return;
      await tx.insert(accountAlerts).values({ userId, kind, detail });
      if (kind === "referral_burst") return;
      const [{ open }] = await tx.select({ open: count() }).from(accountAlerts).where(and(
        eq(accountAlerts.userId, userId), isNull(accountAlerts.resolvedAt), ne(accountAlerts.kind, "referral_burst"),
        gt(accountAlerts.createdAt, new Date(Date.now() - dayMs)),
      ));
      const threshold = isNewAccount(user) ? holdThresholds.newAccount : holdThresholds.established;
      if (open >= threshold) await holdAccount(tx, userId, `Unusual activity: ${open} alerts within 24 hours.`);
    });
  } catch {
    console.error({ event: "account_alert_failed", kind });
  }
}

export async function checkRepeatedText(viewer: Viewer, content: string) {
  if (viewer.role !== "user" || !isNewAccount(viewer)) return;
  const text = comparableText(content);
  if (text.length < minimumRepeatedLength) return;
  try {
    const recent = await db.select({ content: posts.content }).from(posts)
      .where(and(eq(posts.authorId, viewer.id), gt(posts.createdAt, new Date(Date.now() - dayMs))))
      .orderBy(desc(posts.createdAt)).limit(100);
    if (recent.filter((post) => comparableText(post.content) === text).length === repeatedTextCount)
      await raiseAlert(viewer.id, "repeated_text", `Posted the same text ${repeatedTextCount} times`);
  } catch {
    console.error({ event: "repeated_text_check_failed" });
  }
}

export async function checkReferralBurst(inviterId: string) {
  try {
    const [{ joined }] = await db.select({ joined: count() }).from(referrals)
      .where(and(eq(referrals.inviterId, inviterId), gt(referrals.joinedAt, new Date(Date.now() - dayMs))));
    if (joined === referralBurstCount)
      await raiseAlert(inviterId, "referral_burst", `${joined} people joined through this member's link within 24 hours`);
  } catch {
    console.error({ event: "referral_burst_check_failed" });
  }
}
