import { Router } from "express";
import { z } from "zod";

const releases = "https://github.com/ysocialoss/platform/releases/download/";
const manifestUrl = `${releases}android-latest/latest.json`;
const ttlMs = 5 * 60_000;
const retryMs = 30_000;
const timeoutMs = 5_000;

const manifest = z.object({
  url: z.url().transform((url) => new URL(url).href).refine((url) => url.startsWith(releases)),
});

export function createApkResolver(request: typeof fetch = fetch, now = Date.now) {
  let url: string | null = null;
  let expires = 0;
  let pending: Promise<string | null> | null = null;

  async function refresh() {
    try {
      const response = await request(manifestUrl, { signal: AbortSignal.timeout(timeoutMs) });
      if (!response.ok) throw new Error(`latest.json answered ${response.status}`);
      url = manifest.parse(await response.json()).url;
      expires = now() + ttlMs;
    } catch (error) {
      console.error("Android release lookup failed", error);
      expires = now() + retryMs;
    } finally {
      pending = null;
    }
    return url;
  }

  return () => (now() < expires ? Promise.resolve(url) : (pending ??= refresh()));
}

export function androidRouter(resolve = createApkResolver()) {
  const router = Router();
  router.get("/apk", async (_req, res) => {
    const url = await resolve();
    res.set("Cache-Control", "no-store");
    if (url) res.redirect(302, url);
    else res.status(502).json({ error: "apk_unavailable" });
  });
  return router;
}
