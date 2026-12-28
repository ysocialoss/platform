import { Router } from "express";
import { randomBytes } from "node:crypto";
import { and, count, desc, eq, gt, isNull } from "drizzle-orm";
import { z } from "zod";
import { AuthError } from "./auth/provider.ts";
import { requireActiveUser, requireUser } from "./auth/request.ts";
import { db } from "./db/index.ts";
import { invites, referralLinks, referrals, users } from "./db/schema.ts";
import { limitUser } from "./rate-limits.ts";

type Transaction = Parameters<Parameters<typeof db.transaction>[0]>[0];

const listedPeople = 200;
export const inviteCodePattern = /^[A-Za-z0-9_-]{16,64}$/;
const newCode = () => randomBytes(16).toString("base64url");
const canInvite = and(isNull(users.bannedAt), isNull(users.heldAt));

const openInvite = (code: string) => and(
  eq(invites.code, code), isNull(invites.redeemedAt), isNull(invites.revokedAt), gt(invites.expiresAt, new Date()),
);

async function findInviter(database: Transaction | typeof db, code: string) {
  const person = { id: users.id, handle: users.handle, displayName: users.displayName };
  const [link] = await database.select(person).from(referralLinks)
    .innerJoin(users, eq(users.id, referralLinks.userId))
    .where(and(eq(referralLinks.code, code), canInvite));
  if (link) return { ...link, singleUse: false };
  const [invite] = await database.select(person).from(invites)
    .innerJoin(users, eq(users.id, invites.inviterId))
    .where(and(openInvite(code), canInvite));
  return invite ? { ...invite, singleUse: true } : null;
}

export async function recordReferral(tx: Transaction, code: string, userId: string) {
  const inviter = await findInviter(tx, code);
  if (!inviter || inviter.id === userId) return null;
  if (inviter.singleUse) {
    const [redeemed] = await tx.update(invites).set({ redeemedBy: userId, redeemedAt: new Date() })
      .where(openInvite(code)).returning({ id: invites.id });
    if (!redeemed) return null;
  }
  await tx.insert(referrals).values({ userId, inviterId: inviter.id }).onConflictDoNothing();
  return inviter.id;
}

export async function referralCount(userId: string) {
  const [{ joined }] = await db.select({ joined: count() }).from(referrals)
    .innerJoin(users, eq(users.id, referrals.userId))
    .where(and(eq(referrals.inviterId, userId), isNull(users.bannedAt)));
  return joined;
}

async function ownLink(userId: string) {
  await db.insert(referralLinks).values({ userId, code: newCode() }).onConflictDoNothing({ target: referralLinks.userId });
  const [link] = await db.select({ code: referralLinks.code, createdAt: referralLinks.createdAt }).from(referralLinks)
    .where(eq(referralLinks.userId, userId));
  return link;
}

async function resetLink(userId: string) {
  return db.transaction(async (tx) => {
    const now = new Date();
    await tx.update(invites).set({ revokedAt: now })
      .where(and(eq(invites.inviterId, userId), isNull(invites.redeemedAt), isNull(invites.revokedAt)));
    const fresh = { code: newCode(), createdAt: now };
    await tx.insert(referralLinks).values({ userId, ...fresh })
      .onConflictDoUpdate({ target: referralLinks.userId, set: fresh });
    return { code: fresh.code, createdAt: now.toISOString() };
  });
}

const router = Router();
router.use((_req, res, next) => {
  res.set("Cache-Control", "no-store");
  next();
});

router.get("/", async (req, res) => {
  const viewer = await requireActiveUser(req);
  const [link, joined, people] = await Promise.all([
    ownLink(viewer.id),
    referralCount(viewer.id),
    db.select({ handle: users.handle, displayName: users.displayName, joinedAt: referrals.joinedAt }).from(referrals)
      .innerJoin(users, eq(users.id, referrals.userId))
      .where(and(eq(referrals.inviterId, viewer.id), isNull(users.bannedAt)))
      .orderBy(desc(referrals.joinedAt), desc(referrals.userId))
      .limit(listedPeople),
  ]);
  if (!link) throw new AuthError(404, "user_not_found");
  const createdAt = link.createdAt.toISOString();
  res.json({
    link: { code: link.code, createdAt },
    joined,
    people: people.map((person) => ({ ...person, joinedAt: person.joinedAt.toISOString() })),
    // Android up to 0.2.1 only reads the fields below. The empty expiry hides its "Expires" line.
    allowance: joined,
    used: joined,
    remaining: 0,
    invites: [{
      id: viewer.id, code: link.code, createdAt, expiresAt: "", redeemedAt: null, status: "open", redeemedBy: null,
    }],
  });
});

router.post("/reset", async (req, res) => {
  const viewer = await requireUser(req);
  await limitUser("invite", viewer);
  res.json({ link: await resetLink(viewer.id) });
});

router.delete("/:id", async (req, res) => {
  const viewer = await requireUser(req);
  if (req.params.id.toLowerCase() !== viewer.id) throw new AuthError(404, "invite_not_found");
  await limitUser("invite", viewer);
  await resetLink(viewer.id);
  res.sendStatus(204);
});

router.get("/:code", async (req, res) => {
  const code = z.string().regex(inviteCodePattern).safeParse(req.params.code);
  const inviter = code.success ? await findInviter(db, code.data) : null;
  res.json(inviter
    ? { valid: true, inviter: { handle: inviter.handle, displayName: inviter.displayName } }
    : { valid: false, inviter: null });
});

export default router;
