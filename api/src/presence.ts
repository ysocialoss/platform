import { Router } from "express";
import { eq, sql } from "drizzle-orm";
import { z } from "zod";
import { db } from "./db/index.ts";
import { users } from "./db/schema.ts";
import { AuthError } from "./auth/provider.ts";
import { requireApprovedUser, requireUser } from "./auth/request.ts";
import { publishDmChange } from "./dm-events.ts";

const router = Router();
router.use((_req, res, next) => {
  res.set("Cache-Control", "no-store");
  next();
});

router.get("/", async (req, res) => {
  const user = await requireApprovedUser(req);
  const [row] = await db.select({ status: users.presenceStatus }).from(users).where(eq(users.id, user.id));
  res.json({ status: row?.status ?? "online" });
});

const SEEN_WINDOW_SECONDS = 150;
const MAX_LOOKUPS = 100;

router.post("/seen", async (req, res) => {
  const user = await requireUser(req);
  const input = z.strictObject({ away: z.boolean(), client: z.enum(["web", "mobile"]).optional() }).safeParse(req.body);
  if (!input.success) throw new AuthError(400, "invalid_presence");
  const seen = input.data.client === "mobile"
    ? { presenceMobileSeenAt: new Date(), presenceMobileAway: input.data.away }
    : { presenceSeenAt: new Date(), presenceAway: input.data.away };
  await db.update(users).set(seen).where(eq(users.id, user.id));
  res.sendStatus(204);
});

router.get("/users", async (req, res) => {
  const viewer = await requireApprovedUser(req);
  const ids = z.array(z.uuid()).max(MAX_LOOKUPS).safeParse(String(req.query.ids ?? "").split(",").filter(Boolean));
  if (!ids.success) throw new AuthError(400, "invalid_presence");
  if (!ids.data.length) return void res.json({ statuses: {}, mobile: [] });
  const window = sql`now() - make_interval(secs => ${SEEN_WINDOW_SECONDS})`;
  const rows = await db.execute<{ id: string; status: string; mobile: boolean }>(sql`
    select id,
      case
        when not web_seen and not mobile_seen then 'offline'
        when blocked then 'offline'
        when presence_status <> 'online' then presence_status
        when web_active or mobile_active then 'online'
        else 'idle' end as status,
      not blocked and presence_status = 'online' and mobile_active and not web_active and id <> ${viewer.id}::uuid as mobile
    from (
      select u.id, u.presence_status, seen.web_seen, seen.mobile_seen,
        seen.web_seen and not u.presence_away as web_active,
        seen.mobile_seen and not u.presence_mobile_away as mobile_active,
        exists (
          select 1 from user_blocks b
          where (b.blocker_id = u.id and b.blocked_id = ${viewer.id}::uuid) or (b.blocker_id = ${viewer.id}::uuid and b.blocked_id = u.id)
        ) as blocked
      from users u
      cross join lateral (
        select coalesce(u.presence_seen_at >= ${window}, false) as web_seen,
          coalesce(u.presence_mobile_seen_at >= ${window}, false) as mobile_seen
      ) seen
      where u.id in (${sql.join(ids.data.map((id) => sql`${id}::uuid`), sql`, `)}) and u.approved_at is not null and u.banned_at is null
        and (
          u.id = ${viewer.id}::uuid
          or (
            exists (select 1 from user_follows f where f.follower_id = ${viewer.id}::uuid and f.following_id = u.id)
            and exists (select 1 from user_follows f where f.follower_id = u.id and f.following_id = ${viewer.id}::uuid)
          )
        )
    ) as shown`);
  res.json({
    statuses: Object.fromEntries(rows.rows.map((row) => [row.id, row.status])),
    mobile: rows.rows.filter((row) => row.mobile).map((row) => row.id),
  });
});

router.put("/", async (req, res) => {
  const user = await requireUser(req);
  const input = z.strictObject({ status: z.enum(["online", "idle", "dnd", "offline"]) }).safeParse(req.body);
  if (!input.success) throw new AuthError(400, "invalid_status");
  await db.transaction(async (tx) => {
    await tx.update(users).set({ presenceStatus: input.data.status }).where(eq(users.id, user.id));
    await publishDmChange(tx, user.id, { type: "status", status: input.data.status });
  });
  res.json({ status: input.data.status });
});

export default router;
