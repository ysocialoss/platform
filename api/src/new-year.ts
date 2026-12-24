import { randomInt } from "node:crypto";
import { Router } from "express";
import { and, eq, isNotNull, isNull, ne, sql } from "drizzle-orm";
import { z } from "zod";
import { AuthError } from "./auth/provider.ts";
import { requireApprovedUser, requireUser } from "./auth/request.ts";
import { celebrationsNow } from "./berlin-time.ts";
import { notBlockedSql } from "./blocks.ts";
import { db } from "./db/index.ts";
import { newYearInvites, newYearRockets, users, type RocketExplosion } from "./db/schema.ts";
import { builderOpen, newYearSeason, showOpen } from "./new-year-season.ts";
import { mutualFollowSql } from "./post-data.ts";
import { limitUser } from "./rate-limits.ts";

const router = Router();
router.use((_req, res, next) => {
  res.set("Cache-Control", "no-store");
  next();
});

/** Rockets in one show, the viewer's own included. */
export const MAX_ROCKETS = 40;

const rocketSchema = z.strictObject({
  length: z.enum(["short", "medium", "long"]),
  shape: z.enum(["classic", "hat", "bottle", "bulb"]),
  color: z.enum(["gold", "green", "coral", "pink", "white", "forest"]),
  trail: z.enum(["sparks", "ribbon", "stars", "bubbles"]),
});
type Rocket = z.infer<typeof rocketSchema>;

/** For viewers who never built one: only they see it. */
const plainRocket: Rocket = { length: "medium", shape: "classic", color: "green", trail: "sparks" };

/** Out of 100, common to rare. */
export const explosionOdds: readonly [RocketExplosion, number][] = [["burst", 55], ["willow", 28], ["heart", 13], ["cat", 4]];

export function explosionFor(ticket: number): RocketExplosion {
  let left = ticket;
  for (const [explosion, share] of explosionOdds) {
    if (left < share) return explosion;
    left -= share;
  }
  return "burst";
}

const rocketSelection = {
  length: newYearRockets.length,
  shape: newYearRockets.shape,
  color: newYearRockets.color,
  trail: newYearRockets.trail,
};

// The explosion is left out on purpose: it stays a surprise until midnight.
const rocketOf = async (userId: string, year: number) =>
  (await db.select(rocketSelection).from(newYearRockets)
    .where(and(eq(newYearRockets.year, year), eq(newYearRockets.userId, userId))))[0] ?? null;

router.get("/rocket", async (req, res) => {
  const user = await requireApprovedUser(req);
  const at = celebrationsNow();
  const season = newYearSeason(at);
  if (!season) return void res.json({ rocket: null, open: false, invited: true });
  const [rocket, invites] = await Promise.all([
    rocketOf(user.id, season.year),
    db.select({ year: newYearInvites.year }).from(newYearInvites)
      .where(and(eq(newYearInvites.year, season.year), eq(newYearInvites.userId, user.id))),
  ]);
  res.json({ rocket, open: builderOpen(season, at), invited: rocket !== null || invites.length > 0 });
});

router.put("/rocket", async (req, res) => {
  const user = await requireUser(req);
  const rocket = rocketSchema.safeParse(req.body);
  if (!rocket.success) throw new AuthError(400, "invalid_rocket");
  await limitUser("new_year_rocket", user.id);
  // Read last, so nothing slow sits between the check and the save.
  const at = celebrationsNow();
  const season = newYearSeason(at);
  if (!builderOpen(season, at)) throw new AuthError(409, "rocket_locked");
  // The first save decides the explosion. The update leaves it out, so later edits can't roll again.
  await db
    .insert(newYearRockets)
    .values({ year: season.year, userId: user.id, ...rocket.data, explosion: explosionFor(randomInt(100)) })
    .onConflictDoUpdate({
      target: [newYearRockets.year, newYearRockets.userId],
      set: { ...rocket.data, updatedAt: sql`now()` },
    });
  res.json({ rocket: rocket.data, open: true, invited: true });
});

/** The invitation to build a rocket was answered, so no device shows it again. */
router.post("/invite", async (req, res) => {
  const user = await requireUser(req);
  const season = newYearSeason(celebrationsNow());
  if (season) await db.insert(newYearInvites).values({ year: season.year, userId: user.id }).onConflictDoNothing();
  res.json({ invited: true });
});

router.get("/show", async (req, res) => {
  const user = await requireApprovedUser(req);
  const at = celebrationsNow();
  const season = newYearSeason(at);
  if (!showOpen(season, at)) throw new AuthError(409, "new_year_show_closed");
  const guests = (mutualsOnly: boolean) =>
    db
      .select({ handle: users.handle, ...rocketSelection, explosion: newYearRockets.explosion })
      .from(newYearRockets)
      .innerJoin(users, eq(users.id, newYearRockets.userId))
      .where(and(
        eq(newYearRockets.year, season.year),
        ne(newYearRockets.userId, user.id),
        isNotNull(users.approvedAt),
        isNull(users.bannedAt),
        notBlockedSql(user.id, newYearRockets.userId),
        mutualsOnly ? mutualFollowSql(user.id, sql`${newYearRockets.userId}`) : undefined,
      ))
      .orderBy(...(mutualsOnly ? [sql`random()`] : []))
      .limit(mutualsOnly ? MAX_ROCKETS - 1 : MAX_ROCKETS);
  const [[own], everyone] = await Promise.all([
    db.select({ ...rocketSelection, explosion: newYearRockets.explosion }).from(newYearRockets)
      .where(and(eq(newYearRockets.year, season.year), eq(newYearRockets.userId, user.id))),
    // One more than fits is enough to know whether they all fit.
    guests(false),
  ]);
  const others = everyone.length < MAX_ROCKETS ? everyone : await guests(true);
  const view = ({ explosion, handle, ...rocket }: Rocket & { explosion: RocketExplosion; handle: string }) => ({ handle, rocket, explosion });
  res.json({
    own: view({ handle: user.handle, ...(own ?? { ...plainRocket, explosion: "burst" as const }) }),
    others: others.map(view),
  });
});

export default router;
