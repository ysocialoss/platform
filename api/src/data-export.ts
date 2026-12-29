import { Readable } from "node:stream";
import { pipeline } from "node:stream/promises";
import { Router, type Request, type Response } from "express";
import { sql } from "drizzle-orm";
import { z } from "zod";
import { env } from "./config.ts";
import { requireOrigin, requireSessionUser } from "./auth/request.ts";
import { AuthError } from "./auth/provider.ts";
import { expectedStart, expireExports, exportsAvailable } from "./data-export-jobs.ts";
import { db } from "./db/index.ts";
import type { dataExportStatuses } from "./db/schema.ts";
import { limitUser, RateLimitError } from "./rate-limits.ts";
import { readArchive, unwrapArchiveKey } from "./storage/export-archive.ts";

const cooldownSeconds = () => env.STAGING_LOGIN ? 60 : 24 * 60 * 60;
const cooldownEnd = () => sql`u.last_export_at + ${cooldownSeconds()}::int * interval '1 second'`;

type Executor = Pick<typeof db, "execute">;
type StateRow = {
  status: (typeof dataExportStatuses)[number] | null;
  requested_at: string | null;
  expected_at: string | null;
  next_request_at: string | null;
  download: { id: string; readyAt: string; expiresAt: string; files: { part: number; bytes: number }[] } | null;
};
const iso = (value: string | null) => value && new Date(value).toISOString();

async function readState(userId: string, database: Executor = db) {
  const { rows: [row] } = await database.execute<StateRow>(sql`
    select e.status, e.requested_at,
      case when e.status = 'queued' then ${expectedStart()} end as expected_at,
      case when ${cooldownEnd()} > now() then ${cooldownEnd()} end as next_request_at,
      (select json_build_object('id', d.id, 'readyAt', d.ready_at, 'expiresAt', d.expires_at, 'files',
          (select json_agg(json_build_object('part', f.part, 'bytes', f.bytes) order by f.part) from data_export_files f where f.export_id = d.id))
        from data_exports d where d.user_id = u.id and d.status = 'ready' and d.expires_at > now()
        order by d.ready_at desc limit 1) as download
    from users u
    left join lateral (
      select * from data_exports x where x.user_id = u.id order by x.requested_at desc, x.id limit 1
    ) e on true
    where u.id = ${userId}::uuid`);
  if (!row) throw new AuthError(404, "user_not_found");
  const status = row.status === "ready" && !row.download ? "expired" : row.status ?? "none";
  return {
    available: exportsAvailable(),
    status,
    requestedAt: iso(row.requested_at),
    expectedAt: iso(row.expected_at),
    nextRequestAt: iso(row.next_request_at),
    download: row.download && {
      ...row.download,
      readyAt: new Date(row.download.readyAt).toISOString(),
      expiresAt: new Date(row.download.expiresAt).toISOString(),
    },
  };
}

async function requestExport(userId: string) {
  if (!exportsAvailable()) throw new AuthError(503, "export_unavailable");
  return db.transaction(async (tx) => {
    const { rows: [user] } = await tx.execute<{ wait: number | null }>(sql`
      select ceil(extract(epoch from ${cooldownEnd()} - now()))::int as wait from users u where u.id = ${userId}::uuid for update`);
    if (!user) throw new AuthError(404, "user_not_found");
    const { rows: active } = await tx.execute(
      sql`select id from data_exports where user_id = ${userId}::uuid and status in ('queued', 'running')`);
    if (!active.length) {
      if (user.wait !== null && user.wait > 0) throw new RateLimitError("export_rate_limited", user.wait, 1, cooldownSeconds());
      await tx.execute(sql`insert into data_exports (user_id) values (${userId}::uuid)`);
      await tx.execute(sql`update users set last_export_at = now() where id = ${userId}::uuid`);
    }
    return readState(userId, tx);
  });
}

async function sendArchive(req: Request, res: Response, user: { id: string; handle: string }, exportId: string, part: number) {
  await limitUser("export_download", user.id);
  const { rows: [file] } = await db.execute<{ object_key: string; bytes: string; encrypted_key: string; ready_at: string; parts: number }>(sql`
    select f.object_key, f.bytes, e.encrypted_key, e.ready_at,
      (select count(*)::int from data_export_files a where a.export_id = e.id) as parts
    from data_exports e join data_export_files f on f.export_id = e.id
    where e.id = ${exportId}::uuid and e.user_id = ${user.id}::uuid and e.status = 'ready' and e.expires_at > now() and f.part = ${part}::int`);
  if (!file) throw new AuthError(404, "export_not_found");
  const bytes = Number(file.bytes);
  const closed = new AbortController();
  res.once("close", () => closed.abort());
  const frames = readArchive({ part, objectKey: file.object_key, bytes }, unwrapArchiveKey(file.encrypted_key), closed.signal);
  let first: IteratorResult<Buffer, void>;
  try {
    first = await frames.next();
  } catch {
    throw new AuthError(503, "export_unavailable");
  }
  const suffix = file.parts > 1 ? `-part-${part}-of-${file.parts}` : "";
  res.set({
    "Content-Type": "application/zip",
    "Content-Length": String(bytes),
    "Content-Disposition": `attachment; filename="ysocial-${user.handle}-${new Date(file.ready_at).toISOString().slice(0, 10)}${suffix}.zip"`,
    "X-Content-Type-Options": "nosniff",
  });
  try {
    await pipeline(Readable.from((async function* () {
      if (!first.done) yield first.value;
      yield* frames;
    })()), res);
  } catch {
    if (!closed.signal.aborted) console.warn({ event: "data_export_download_failed", exportId });
    res.destroy();
  }
}

const exportId = (req: Request) => {
  const id = z.uuid().safeParse(req.params.id);
  if (!id.success) throw new AuthError(404, "export_not_found");
  return id.data;
};

const router = Router();
router.use(["/export", "/exports"], (_req, res, next) => {
  res.set("Cache-Control", "no-store");
  next();
});

router.get("/exports", async (req, res) => {
  const user = await requireSessionUser(req);
  res.json(await readState(user.id));
});

router.post("/exports", async (req, res) => {
  requireOrigin(req);
  const user = await requireSessionUser(req);
  res.status(202).json(await requestExport(user.id));
});

router.get("/exports/:id/files/:part", async (req, res) => {
  const user = await requireSessionUser(req);
  const part = z.coerce.number().int().min(1).max(100_000).safeParse(req.params.part);
  if (!part.success) throw new AuthError(404, "export_not_found");
  await sendArchive(req, res, user, exportId(req), part.data);
});

router.delete("/exports/:id", async (req, res) => {
  requireOrigin(req);
  const user = await requireSessionUser(req);
  const expired = await expireExports(db, sql`id = ${exportId(req)}::uuid and user_id = ${user.id}::uuid`);
  if (!expired) throw new AuthError(404, "export_not_found");
  res.sendStatus(204);
});

// Android versions from before the queue expect the finished ZIP here, or a rate limit error.
router.get("/export", async (req, res) => {
  const user = await requireSessionUser(req);
  const { download } = await readState(user.id);
  if (download?.files.length === 1) return sendArchive(req, res, user, download.id, 1);
  if (download) throw new AuthError(409, "export_has_parts");
  await requestExport(user.id);
  throw new AuthError(429, "export_rate_limited");
});

export default router;
