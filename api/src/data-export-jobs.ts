import { randomUUID } from "node:crypto";
import { sql } from "drizzle-orm";
import { env } from "./config.ts";
import { collectExport } from "./data-export-collect.ts";
import { db } from "./db/index.ts";
import { abortUpload, ExportArchive, newArchiveKey, wrapArchiveKey } from "./storage/export-archive.ts";
import { queueDeletion } from "./storage/media-lifecycle.ts";
import { avatarStorage } from "./storage/r2.ts";

const CLAIM_LOCK = 7_001_090;
const leaseSeconds = 60;
const heartbeatMs = 20_000;
const pollMs = 15_000;
const maxAttempts = 5;
export const archiveDays = 7;

type Transaction = Parameters<Parameters<typeof db.transaction>[0]>[0];
type Job = { id: string; userId: string; attempts: number; lease: string };

class LeaseLost extends Error {}

export const exportsAvailable = () => avatarStorage !== null && env.SESSION_ENCRYPTION_KEY !== undefined;

const maxWait = () => sql`${env.DATA_EXPORT_MAX_WAIT_HOURS}::int * interval '1 hour'`;
const berlin = (at: ReturnType<typeof sql>) => sql`(${at} at time zone 'Europe/Berlin')`;

export function windowOpen(at = sql`now()`) {
  const { DATA_EXPORT_WINDOW_START: start, DATA_EXPORT_WINDOW_END: end } = env;
  if (start === end) return sql`true`;
  const hour = sql`extract(hour from ${berlin(at)})::int`;
  return start < end
    ? sql`(${hour} >= ${start}::int and ${hour} < ${end}::int)`
    : sql`(${hour} >= ${start}::int or ${hour} < ${end}::int)`;
}

export function nextWindow(at = sql`now()`) {
  const start = env.DATA_EXPORT_WINDOW_START;
  const local = berlin(at);
  return sql`((date_trunc('day', ${local}) + ${start}::int * interval '1 hour'
    + case when extract(hour from ${local})::int >= ${start}::int then interval '1 day' else interval '0' end) at time zone 'Europe/Berlin')`;
}

export const expectedStart = () => sql`case
  when ${windowOpen()} or e.requested_at + ${maxWait()} <= now() then greatest(now(), e.run_at)
  else greatest(least(${nextWindow()}, e.requested_at + ${maxWait()}), e.run_at) end`;

async function claimExport(): Promise<Job | "exhausted" | null> {
  const lease = randomUUID();
  const claimed = await db.transaction(async (tx) => {
    const { rows: [claim] } = await tx.execute<{ locked: boolean }>(sql`select pg_try_advisory_xact_lock(${CLAIM_LOCK}) as locked`);
    if (!claim.locked) return null;
    const { rows: [active] } = await tx.execute<{ total: number }>(
      sql`select count(*)::int as total from data_exports where status = 'running' and lease_until > now()`);
    if (active.total >= env.DATA_EXPORT_CONCURRENCY) return null;
    const { rows: [due] } = await tx.execute<{ id: string; user_id: string; attempts: number }>(sql`
      select e.id, e.user_id, e.attempts from data_exports e
      where (e.status = 'running' and e.lease_until <= now())
        or (e.status = 'queued' and e.run_at <= now() and (${windowOpen()} or e.requested_at + ${maxWait()} <= now()))
      order by e.requested_at limit 1 for update skip locked`);
    if (!due) return null;
    if (due.attempts >= maxAttempts) return { job: due, failed: true };
    await tx.execute(sql`
      update data_exports set status = 'running', lease = ${lease}::uuid, lease_until = now() + ${leaseSeconds}::int * interval '1 second',
        attempts = attempts + 1, started_at = now() where id = ${due.id}::uuid`);
    return { job: due, failed: false };
  });
  if (!claimed) return null;
  const { job, failed } = claimed;
  if (!failed) return { id: job.id, userId: job.user_id, attempts: job.attempts + 1, lease };
  await failExport({ id: job.id, userId: job.user_id }, sql`(status = 'queued' or lease_until <= now())`);
  return "exhausted";
}

async function failExport(job: Pick<Job, "id" | "userId">, owned: ReturnType<typeof sql>) {
  const failed = await db.transaction(async (tx) => {
    await tx.execute(sql`select id from users where id = ${job.userId}::uuid for update`);
    const { rows } = await tx.execute(sql`
      update data_exports set status = 'failed', lease = null, lease_until = null
      where id = ${job.id}::uuid and status in ('queued', 'running') and ${owned} returning id`);
    if (!rows.length) return false;
    await tx.execute(sql`delete from data_export_files where export_id = ${job.id}::uuid`);
    await tx.execute(sql`update users set last_export_at = null where id = ${job.userId}::uuid`);
    return true;
  });
  if (failed) console.error({ event: "data_export_failed", exportId: job.id });
}

const owns = (job: Job) => sql`id = ${job.id}::uuid and lease = ${job.lease}::uuid and status = 'running'`;

async function requireLease(tx: Transaction, job: Job) {
  const { rows } = await tx.execute(sql`select id from data_exports where ${owns(job)} for update`);
  if (!rows.length) throw new LeaseLost();
}

async function discardFiles(job: Job) {
  const { rows } = await db.transaction(async (tx) => {
    await requireLease(tx, job);
    return tx.execute<{ object_key: string; upload_id: string | null }>(
      sql`delete from data_export_files where export_id = ${job.id}::uuid returning object_key, upload_id`);
  });
  for (const file of rows) if (file.upload_id) await abortUpload(file.object_key, file.upload_id);
}

async function publishExport(job: Job, key: Buffer) {
  await db.transaction(async (tx) => {
    const { rows } = await tx.execute(sql`
      update data_exports set status = 'ready', lease = null, lease_until = null, ready_at = now(),
        expires_at = now() + ${archiveDays}::int * interval '1 day', encrypted_key = ${wrapArchiveKey(key)}
      where ${owns(job)} returning id`);
    if (!rows.length) throw new LeaseLost();
    await expireExports(tx, sql`user_id = ${job.userId}::uuid and id <> ${job.id}::uuid`);
  });
}

export async function expireExports(tx: Pick<typeof db, "execute">, where = sql`expires_at <= now()`) {
  const { rows } = await tx.execute(sql`
    with gone as (
      update data_exports set status = 'expired', encrypted_key = null where status = 'ready' and ${where} returning id
    ), removed as (
      delete from data_export_files f using gone where f.export_id = gone.id
    ) select id from gone`);
  return rows.length;
}

async function requeueExport(job: Job, { delaySeconds, countAttempt }: { delaySeconds: number; countAttempt: boolean }) {
  await db.transaction(async (tx) => {
    const { rows } = await tx.execute(sql`
      update data_exports set status = 'queued', lease = null, lease_until = null,
        run_at = now() + ${delaySeconds}::int * interval '1 second', attempts = attempts - ${countAttempt ? 0 : 1}::int
      where ${owns(job)} returning id`);
    if (rows.length) await tx.execute(sql`delete from data_export_files where export_id = ${job.id}::uuid`);
  });
}

function keepLease(job: Job, controller: AbortController) {
  let confirmedAt = Date.now();
  let beating = false;
  const timer = setInterval(async () => {
    if (beating) return;
    beating = true;
    const startedAt = Date.now();
    try {
      const { rows } = await db.execute(sql`
        update data_exports set lease_until = now() + ${leaseSeconds}::int * interval '1 second' where ${owns(job)} returning id`);
      if (rows.length) confirmedAt = startedAt;
      else controller.abort(new LeaseLost());
    } catch {
      console.warn({ event: "data_export_heartbeat_failed", exportId: job.id });
      if (Date.now() - confirmedAt > leaseSeconds * 1000) controller.abort(new LeaseLost());
    } finally {
      beating = false;
    }
  }, heartbeatMs);
  timer.unref();
  return () => clearInterval(timer);
}

export async function processDataExport({ stop, partBytes }: { stop?: AbortSignal; partBytes?: number } = {}) {
  const job = await claimExport();
  if (!job) return false;
  if (job === "exhausted") return true;
  const controller = new AbortController();
  const stopHeartbeat = keepLease(job, controller);
  const signal = stop ? AbortSignal.any([controller.signal, stop]) : controller.signal;
  const key = newArchiveKey();
  const archive = new ExportArchive({
    key, signal, partBytes,
    hooks: {
      opened: ({ part, objectKey, uploadId }) => db.transaction(async (tx) => {
        await requireLease(tx, job);
        await tx.execute(sql`
          insert into data_export_files (export_id, part, object_key, upload_id)
          values (${job.id}::uuid, ${part}::int, ${objectKey}, ${uploadId})`);
      }),
      completed: async ({ objectKey, bytes }) => {
        const { rows } = await db.execute(sql`
          update data_export_files set bytes = ${bytes}::bigint, upload_id = null where object_key = ${objectKey} returning part`);
        if (rows.length) return;
        await queueDeletion(db, objectKey);
        throw new LeaseLost();
      },
    },
  });
  const startedAt = performance.now();
  try {
    await discardFiles(job);
    await collectExport(job.userId, archive, { signal, tolerateUnreadable: job.attempts >= maxAttempts });
    await archive.finish();
    await publishExport(job, key);
    console.info({ event: "data_export_ready", exportId: job.id, ms: Math.round(performance.now() - startedAt) });
  } catch (error) {
    await archive.abort();
    if (error instanceof LeaseLost || controller.signal.aborted) {
      console.warn({ event: "data_export_lease_lost", exportId: job.id });
    } else if (stop?.aborted) {
      await requeueExport(job, { delaySeconds: 0, countAttempt: false });
    } else if (job.attempts >= maxAttempts) {
      await failExport(job, sql`lease = ${job.lease}::uuid`);
    } else {
      const cause = error instanceof Error && error.cause instanceof Error ? error.cause : error;
      console.warn({
        event: "data_export_retry", exportId: job.id, attempt: job.attempts,
        error: cause instanceof Error ? cause.name : undefined, code: (cause as { code?: string } | null)?.code,
      });
      await requeueExport(job, { delaySeconds: 300 * 2 ** (job.attempts - 1), countAttempt: true });
    }
  } finally {
    stopHeartbeat();
  }
  return true;
}

export function startDataExports() {
  if (!exportsAvailable()) return async () => {};
  const stop = new AbortController();
  let current: Promise<void> | undefined;
  async function work() {
    try {
      await expireExports(db);
      while (!stop.signal.aborted && await processDataExport({ stop: stop.signal }));
    } catch {
      console.error({ event: "data_exports_unavailable" });
    }
  }
  function tick() {
    current ??= work().finally(() => { current = undefined; });
  }
  tick();
  const timer = setInterval(tick, pollMs);
  timer.unref();
  return async () => {
    clearInterval(timer);
    stop.abort();
    await current;
  };
}
