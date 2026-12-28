import { Router } from "express";
import { and, desc, eq, inArray, isNull, sql } from "drizzle-orm";
import { z } from "zod";
import { releaseAccount, resolveAlerts } from "./account-holds.ts";
import { requireAdminWrite, requireStaff } from "./admin-access.ts";
import { AuthError } from "./auth/provider.ts";
import { db } from "./db/index.ts";
import { moderationActivity, users } from "./db/schema.ts";
import { userSelection } from "./user-data.ts";

type Transaction = Parameters<Parameters<typeof db.transaction>[0]>[0];

const router = Router();
const pageSize = 25;
const query = z.object({
  tab: z.enum(["held", "alerts", "new"]).default("held"),
  page: z.coerce.number().int().min(1).max(1_000_000).default(1),
});

const hasOpenAlerts = sql`exists (select 1 from account_alerts a where a.user_id = users.id and a.resolved_at is null)`;
const lastAlert = sql`(select max(a.created_at) from account_alerts a where a.user_id = users.id and a.resolved_at is null)`;
const tabs = {
  held: { where: and(sql`${users.heldAt} is not null`, isNull(users.bannedAt)), order: users.heldAt },
  alerts: { where: and(isNull(users.heldAt), isNull(users.bannedAt), hasOpenAlerts), order: desc(lastAlert) },
  new: { where: and(sql`${users.newUntil} > now()`, isNull(users.bannedAt)), order: desc(users.createdAt) },
};

router.get("/", async (req, res) => {
  const viewer = await requireStaff(req);
  const input = query.safeParse(req.query);
  if (!input.success) throw new AuthError(400, "invalid_accounts_query");
  const { tab, page } = input.data;
  const rows = await db.select({
    id: users.id,
    handle: users.handle,
    name: users.displayName,
    avatarUrl: userSelection.avatarUrl,
    joined: users.createdAt,
    newUntil: users.newUntil,
    heldAt: users.heldAt,
    holdReason: users.holdReason,
    invitedBy: sql<string | null>`(select i.handle from referrals r join users i on i.id = r.inviter_id where r.user_id = users.id)`,
    postCount: sql<number>`(select count(*)::int from posts p where p.author_id = users.id)`,
    followingCount: sql<number>`(select count(*)::int from user_follows f where f.follower_id = users.id)`,
    alerts: sql<{ id: string; kind: string; detail: string; createdAt: string }[]>`coalesce((
      select json_agg(json_build_object('id', a.id, 'kind', a.kind, 'detail', a.detail, 'createdAt', a.created_at) order by a.created_at desc)
      from (select * from account_alerts where user_id = users.id and resolved_at is null order by created_at desc limit 20) a), '[]')`,
    recentPosts: sql<{ id: string; content: string; createdAt: string }[]>`coalesce((
      select json_agg(json_build_object('id', p.id, 'content', left(p.content, 280), 'createdAt', p.created_at) order by p.created_at desc)
      from (select id, content, created_at from posts where author_id = users.id order by created_at desc limit 3) p), '[]')`,
  }).from(users).where(tabs[tab].where).orderBy(tabs[tab].order, users.id)
    .limit(pageSize + 1).offset((page - 1) * pageSize);
  res.json({ accounts: rows.slice(0, pageSize), hasNextPage: rows.length > pageSize, canManage: viewer.role === "admin" });
});

async function manage(viewerId: string, rawId: string, action: string, apply: (tx: Transaction, id: string) => Promise<unknown>) {
  const id = z.uuid().safeParse(rawId);
  if (!id.success) throw new AuthError(404, "user_not_found");
  const targetId = id.data.toLowerCase();
  await db.transaction(async (tx) => {
    const locked = await tx.select({ id: users.id, role: users.role, handle: users.handle, bannedAt: users.bannedAt })
      .from(users).where(inArray(users.id, [viewerId, targetId])).orderBy(users.id).for("update");
    const actor = locked.find((user) => user.id === viewerId);
    if (actor?.role !== "admin" || actor.bannedAt) throw new AuthError(403, "admin_required");
    const target = locked.find((user) => user.id === targetId);
    if (!target) throw new AuthError(404, "user_not_found");
    if (!await apply(tx, target.id)) return;
    await tx.insert(moderationActivity).values({
      actorId: actor.id, actorHandle: actor.handle, targetId: target.id, targetHandle: target.handle, action,
    });
  });
}

router.post("/:id/release", async (req, res) => {
  const viewer = await requireAdminWrite(req);
  await manage(viewer.id, req.params.id, "releaseUser", releaseAccount);
  res.sendStatus(204);
});

router.post("/:id/dismiss-alerts", async (req, res) => {
  const viewer = await requireAdminWrite(req);
  await manage(viewer.id, req.params.id, "dismissAlerts", async (tx, id) => {
    const [held] = await tx.select({ heldAt: users.heldAt }).from(users).where(eq(users.id, id));
    if (held?.heldAt) throw new AuthError(409, "account_on_hold");
    return resolveAlerts(tx, id);
  });
  res.sendStatus(204);
});

export default router;
