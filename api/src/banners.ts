import { limitUser } from "./rate-limits.ts";
import {
  replaceProfileMedia,
} from "./storage/media-lifecycle.ts";
import { bannerCropSchema } from "./storage/banner-crop.ts";
import { searchGifs, selectedGifUrl } from "./storage/klipy.ts";
import { Router } from "express";
import { eq } from "drizzle-orm";
import { z } from "zod";
import { requireProfileOwner } from "./auth/request.ts";
import { AuthError } from "./auth/provider.ts";
import { db } from "./db/index.ts";
import { users } from "./db/schema.ts";
import { stageBannerUpload } from "./storage/profile-upload.ts";
import { getAvatar } from "./storage/r2.ts";
import { defaultBannerNames, defaultBannerPath } from "./user-data.ts";

const defaultBannerNameSchema = z.enum(defaultBannerNames);

const router = Router();
router.use((_req, res, next) => {
  res.set({ "Cache-Control": "no-store", "X-Content-Type-Options": "nosniff" });
  next();
});
router.post("/gifs/search", async (req, res) => {
  const viewer = await requireProfileOwner(req);
  await limitUser("search", viewer.id);
  const input = z
    .object({
      query: z.string().trim().max(100).default(""),
      page: z.number().int().min(1).max(100).default(1),
    })
    .safeParse(req.body);
  if (!input.success) throw new AuthError(400, "invalid_search");
  res.json(await searchGifs(input.data.query, input.data.page, viewer.id));
});
router.post("/gifs", async (req, res) => {
  const viewer = await requireProfileOwner(req);
  const input = z
    .object({
      token: z.string().max(4096),
      crop: bannerCropSchema.nullable().default(null),
    })
    .safeParse(req.body);
  if (!input.success) throw new AuthError(400, "invalid_gif_selection");
  const url = selectedGifUrl(input.data.token, viewer.id);
  await replaceProfileMedia(viewer.id, {
    kind: "banner",
    key: null,
    url,
    crop: input.data.crop,
  });
  res.json({ bannerUrl: url });
});
router.put("/me", async (req, res) => {
  const viewer = await requireProfileOwner(req);
  await limitUser("upload", viewer.id);
  const media = await stageBannerUpload(req, res, viewer.id);
  await replaceProfileMedia(viewer.id, media);
  res.json({ bannerUrl: `/api/${media.key}` });
});
router.put("/me/default", async (req, res) => {
  const viewer = await requireProfileOwner(req);
  await limitUser("profile_update", viewer.id);
  const input = z
    .strictObject({ name: defaultBannerNameSchema })
    .safeParse(req.body);
  if (!input.success) throw new AuthError(400, "invalid_banner");
  await db
    .update(users)
    .set({ bannerDefault: input.data.name, updatedAt: new Date() })
    .where(eq(users.id, viewer.id));
  await replaceProfileMedia(viewer.id, {
    kind: "banner",
    key: null,
    url: null,
    crop: null,
  });
  res.json({ bannerUrl: `${defaultBannerPath}${input.data.name}` });
});
router.delete("/me", async (req, res) => {
  const viewer = await requireProfileOwner(req);
  await replaceProfileMedia(viewer.id, {
    kind: "banner",
    key: null,
    url: null,
    crop: null,
  });
  const [row] = await db
    .select({ bannerDefault: users.bannerDefault })
    .from(users)
    .where(eq(users.id, viewer.id))
    .limit(1);
  res.json({
    bannerUrl: `${defaultBannerPath}${row?.bannerDefault ?? defaultBannerNames[0]}`,
  });
});
router.get("/default/:file", async (req, res) => {
  const file = defaultBannerNameSchema.safeParse(req.params.file);
  if (!file.success) throw new AuthError(404, "banner_not_found");
  const body = await getAvatar(`defaults/${file.data}`);
  res
    .set("Cache-Control", "public, max-age=3600")
    .type("image/avif")
    .send(Buffer.from(body));
});
router.get("/:file", async (req, res) => {
  const file = z
    .string()
    .regex(/^[a-f0-9-]{36}\.(avif|webp|gif|jpg|png)$/)
    .safeParse(req.params.file);
  if (
    !file.success ||
    !z.string().uuid().safeParse(file.data.split(".")[0]).success
  )
    throw new AuthError(404, "banner_not_found");
  const key = `banners/${file.data}`;
  const [user] = await db
    .select({ id: users.id })
    .from(users)
    .where(eq(users.bannerKey, key))
    .limit(1);
  if (!user) throw new AuthError(404, "banner_not_found");
  res
    .type(key.split(".").pop() ?? "application/octet-stream")
    .send(Buffer.from(await getAvatar(key)));
});
export default router;
