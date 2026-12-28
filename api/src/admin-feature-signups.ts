import { Router } from "express";
import { eq } from "drizzle-orm";
import { z } from "zod";
import { requireAdminWrite, requireStaff } from "./admin-access.ts";
import { readSetting, signupsOpenSetting, writeSetting } from "./app-settings.ts";
import { AuthError } from "./auth/provider.ts";
import { db } from "./db/index.ts";
import { moderationActivity, users } from "./db/schema.ts";

const router = Router();

router.get("/", async (req, res) => {
  const viewer = await requireStaff(req);
  res.json({ open: await readSetting(db, signupsOpenSetting), canEdit: viewer.role === "admin" });
});

router.put("/", async (req, res) => {
  const viewer = await requireAdminWrite(req);
  const input = z.strictObject({ open: z.boolean() }).safeParse(req.body);
  if (!input.success) throw new AuthError(400, "invalid_signups_setting");
  const { open } = input.data;
  await db.transaction(async (tx) => {
    const [actor] = await tx.select({ id: users.id, handle: users.handle, role: users.role, bannedAt: users.bannedAt })
      .from(users).where(eq(users.id, viewer.id)).for("update");
    if (actor?.role !== "admin" || actor.bannedAt) throw new AuthError(403, "admin_required");
    if (await readSetting(tx, signupsOpenSetting) === open) return;
    await writeSetting(tx, signupsOpenSetting, open ? null : false, actor.id);
    await tx.insert(moderationActivity).values({
      actorId: actor.id, actorHandle: actor.handle, targetId: actor.id, targetHandle: actor.handle,
      action: open ? "openSignups" : "pauseSignups",
    });
  });
  res.json({ open, canEdit: true });
});

export default router;
