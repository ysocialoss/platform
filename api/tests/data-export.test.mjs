import assert from "node:assert/strict";
import { fork } from "node:child_process";
import { randomBytes, randomUUID } from "node:crypto";
import { once } from "node:events";
import test from "node:test";
import { fileURLToPath } from "node:url";
import { config } from "dotenv";
import { sql } from "drizzle-orm";
import { migrate } from "drizzle-orm/node-postgres/migrator";
import { strFromU8, unzipSync } from "fflate";
import pg from "pg";
import sharp from "sharp";
import { fakeR2 } from "./helpers/fake-r2.mjs";

config({ path: new URL("../.env", import.meta.url), quiet: true });

test("data exports queue, collect at night, and stay private, encrypted and complete", { timeout: 120_000 }, async (t) => {
  const admin = new pg.Pool({ connectionString: process.env.DATABASE_URL });
  const name = `ysocial_export_test_${randomUUID().replaceAll("-", "")}`;
  const url = new URL(process.env.DATABASE_URL);
  url.pathname = `/${name}`;
  let database;
  let server;
  try {
    await admin.query(`CREATE DATABASE ${name}`);
    Object.assign(process.env, {
      DATABASE_URL: url.href, NODE_ENV: "development", APP_ORIGIN: "http://localhost:3000",
      SESSION_ENCRYPTION_KEY: "a".repeat(64), NSFW_CHECK_URL: "http://127.0.0.1:9",
      R2_ACCOUNT_ID: "a".repeat(32), R2_BUCKET: "export-tests", R2_ACCESS_KEY_ID: "test", R2_SECRET_ACCESS_KEY: "test",
      DATA_EXPORT_WINDOW_START: "0", DATA_EXPORT_WINDOW_END: "0", OPERATOR_NAME: "Test Operator", PRIVACY_EMAIL: "privacy@example.test",
    });
    database = await import("../src/db/index.ts");
    const { app } = await import("../src/app.ts");
    const { env } = await import("../src/config.ts");
    const { hash } = await import("../src/auth/secrets.ts");
    const { avatarStorage } = await import("../src/storage/r2.ts");
    const { flushMediaDeletions } = await import("../src/storage/media-lifecycle.ts");
    const { sweepUnusedMedia } = await import("../src/storage/media-sweep.ts");
    const { runRetention } = await import("../src/retention.ts");
    const { processDataExport, expireExports, windowOpen, nextWindow } = await import("../src/data-export-jobs.ts");
    await migrate(database.db, { migrationsFolder: fileURLToPath(new URL("../drizzle", import.meta.url)) });
    const query = async (text, values) => (await database.pool.query(text, values)).rows;

    const uploads = new Map();
    let onGet = () => {};
    let onPut = () => {};
    const objects = fakeR2(t, avatarStorage, {
      uploads, missingIs404: true, onGet: (...args) => onGet(...args), onPut: (...args) => onPut(...args),
    });
    const archives = () => [...objects.keys()].filter((key) => key.startsWith("data-exports/"));

    async function account(handle) {
      const [user] = await query("INSERT INTO users (handle, approved_at) VALUES ($1, now()) RETURNING id", [handle]);
      const [identity] = await query("INSERT INTO auth_identities (issuer, subject, user_id) VALUES ('https://test.invalid', $1, $2) RETURNING id", [handle, user.id]);
      const token = randomUUID();
      await query("INSERT INTO auth_sessions (token_hash, identity_id, encrypted_tokens, refresh_after, expires_at) VALUES ($1, $2, 'unused', now() + interval '1 day', now() + interval '2 days')", [hash(token), identity.id]);
      return { id: user.id, handle, cookie: `session=${token}` };
    }
    server = app.listen(0, "127.0.0.1");
    await once(server, "listening");
    const base = `http://127.0.0.1:${server.address().port}`;
    const call = (who, method, path, origin = "http://localhost:3000") =>
      fetch(`${base}/api/me/${path}`, { method, headers: { ...(who && { Cookie: who.cookie }), Origin: origin } });
    const state = async (who) => (await call(who, "GET", "exports")).json();
    const request = async (who) => {
      const response = await call(who, "POST", "exports");
      assert.equal(response.status, 202);
      return response.json();
    };
    const download = async (who, part = 1) => {
      const { download: ready } = await state(who);
      const response = await call(who, "GET", `exports/${ready.id}/files/${part}`);
      assert.equal(response.status, 200);
      return unzipSync(new Uint8Array(await response.arrayBuffer()));
    };
    const json = (files, file) => JSON.parse(strFromU8(files[file]));
    const again = (who) => query("UPDATE users SET last_export_at = NULL WHERE id = $1", [who.id]);
    const picture = (r) => sharp({ create: { width: 12, height: 8, channels: 3, background: { r, g: 90, b: 40 } } }).avif().toBuffer();

    const alice = await account("alice");
    const bob = await account("bob");
    const [remote, legacy, drafted, avatar, hidden] = await Promise.all([10, 60, 110, 160, 210].map(picture));
    const sound = randomBytes(4096);
    const newPost = async (who, content = "hello", extra = "NULL") =>
      (await query(`INSERT INTO posts (author_id, content, voice) VALUES ($1, $2, ${extra}) RETURNING id`, [who.id, content]))[0].id;
    const post = await newPost(alice);
    const voiceKey = `voices/${randomUUID()}.m4a`;
    await newPost(alice, "voice", `'{"key":"${voiceKey}"}'`);
    const illegalPost = await newPost(alice, "illegal");
    await query("UPDATE posts SET hidden_at = now() WHERE id = $1", [illegalPost]);
    await query("INSERT INTO moderation_decisions (user_id, action, target_type, target_key, ground_type, ground_ref, facts) VALUES ($1, 'hide_post', 'post', $2, 'illegal', 'x', 'x')", [alice.id, illegalPost]);
    const [draft] = await query("INSERT INTO post_drafts (user_id, content) VALUES ($1, 'draft') RETURNING id", [alice.id]);
    const image = async (postId, draftId, body, inline = false) => {
      const key = inline ? null : `post-images/${randomUUID()}.avif`;
      if (key) objects.set(key, body);
      const [row] = await query("INSERT INTO post_images (uploader_id, post_id, draft_id, object_key, data, expires_at) VALUES ($1, $2, $3, $4, $5, now() + interval '1 hour') RETURNING id",
        [alice.id, postId, draftId, key, inline ? body : null]);
      return row.id;
    };
    const remoteId = await image(post, null, remote);
    const legacyId = await image(post, null, legacy, true);
    const draftedId = await image(null, draft.id, drafted);
    const illegalId = await image(illegalPost, null, hidden);
    const avatarKey = `avatars/${randomUUID()}.avif`;
    const goneKey = `avatars/${randomUUID()}.avif`;
    objects.set(avatarKey, avatar);
    objects.set(voiceKey, sound);
    await query("UPDATE users SET avatar_key = $2 WHERE id = $1", [alice.id, avatarKey]);
    await query("INSERT INTO avatar_history (key, user_id) VALUES ($1, $3), ($2, $3)", [avatarKey, goneKey, alice.id]);
    await query("INSERT INTO post_image_flags (uploader_id, filename, object_key) VALUES ($1, 'beach.jpg', 'post-images/flag.avif')", [alice.id]);
    await query("INSERT INTO moderation_activity (actor_id, actor_handle, target_id, target_handle, action, detail) SELECT $2, 'secret_staff', $1, 'alice', a, 'Incident 1' FROM unnest(ARRAY['approveUser', 'suspectedCsam', 'escalateReport', 'updateSafetyIncident', 'dismissReport']) a", [alice.id, bob.id]);
    await query("INSERT INTO reports (reporter_id, reporter_handle, target_type, target_key, target_user_id, target_handle, reason, details, snapshot) VALUES ($1, 'bob', 'user', $2, $2, 'alice', 'spam', 'secret report', '{}')", [bob.id, alice.id]);
    await query("INSERT INTO feed_events (user_id, type, origin, created_at) SELECT $1, 'open', 'client', now() FROM generate_series(1, 1203)", [alice.id]);

    await t.test("many simultaneous requests create one job", async () => {
      assert.equal((await state(alice)).status, "none");
      assert.equal((await call(null, "GET", "exports")).status, 401);
      assert.equal((await call(alice, "POST", "exports", "https://evil.invalid")).status, 403);
      const responses = await Promise.all(Array.from({ length: 20 }, () => call(alice, "POST", "exports")));
      assert.ok(responses.every((response) => response.status === 202));
      assert.equal((await query("SELECT count(*)::int AS total FROM data_exports"))[0].total, 1);
      const queued = await state(alice);
      assert.equal(queued.status, "queued");
      assert.ok(Date.parse(queued.nextRequestAt) - Date.now() > 23 * 3600_000);
      assert.equal(queued.download, null);
    });

    await t.test("jobs wait for the night, but never longer than the maximum", async () => {
      Object.assign(env, { DATA_EXPORT_WINDOW_START: 2, DATA_EXPORT_WINDOW_END: 6 });
      const at = async (build, time) =>
        (await database.db.execute(sql`select ${build(sql`${time}::timestamptz`)} as value`)).rows[0].value;
      for (const [time, open] of [
        ["2026-07-01T23:59:00Z", false], ["2026-07-02T00:00:00Z", true], ["2026-07-02T03:59:00Z", true], ["2026-07-02T04:00:00Z", false],
        ["2026-12-24T00:59:00Z", false], ["2026-12-24T01:00:00Z", true], ["2026-12-24T05:00:00Z", false],
        ["2027-03-28T01:00:00Z", true], ["2027-03-28T04:00:00Z", false],
      ]) assert.equal(await at(windowOpen, time), open, time);
      for (const [time, next] of [
        ["2026-07-02T10:00:00Z", "2026-07-03T00:00:00.000Z"], ["2026-12-24T00:30:00Z", "2026-12-24T01:00:00.000Z"],
        ["2027-03-27T12:00:00Z", "2027-03-28T01:00:00.000Z"], ["2026-10-24T12:00:00Z", "2026-10-25T01:00:00.000Z"],
      ]) assert.equal(new Date(await at(nextWindow, time)).toISOString(), next, time);

      const [{ hour }] = await query("SELECT extract(hour FROM now() AT TIME ZONE 'Europe/Berlin')::int AS hour");
      Object.assign(env, { DATA_EXPORT_WINDOW_START: (hour + 3) % 24, DATA_EXPORT_WINDOW_END: (hour + 5) % 24 });
      assert.equal(await processDataExport(), false);
      const expected = Date.parse((await state(alice)).expectedAt) - Date.now();
      assert.ok(expected > 1.9 * 3600_000 && expected <= 3 * 3600_000 + 1000);
      await query("UPDATE data_exports SET requested_at = now() - interval '49 hours'");
    });

    await t.test("an outage retries later and leaves nothing behind", async () => {
      onGet = (_request, key) => {
        if (key.startsWith("post-images/")) throw new Error("Simulated outage");
      };
      assert.equal(await processDataExport(), true);
      onGet = () => {};
      const [job] = await query("SELECT status, attempts, run_at > now() + interval '4 minutes' AS later FROM data_exports");
      assert.deepEqual(job, { status: "queued", attempts: 1, later: true });
      assert.equal(uploads.size, 0);
      assert.deepEqual(archives(), []);
      assert.equal(await processDataExport(), false);
      await query("UPDATE data_exports SET run_at = now()");
      assert.equal(await processDataExport(), true);
      Object.assign(env, { DATA_EXPORT_WINDOW_START: 0, DATA_EXPORT_WINDOW_END: 0 });
    });

    await t.test("the archive holds every image intact and withholds what it must", async () => {
      const ready = await state(alice);
      assert.equal(ready.status, "ready");
      assert.equal(ready.download.files.length, 1);
      const files = await download(alice);
      for (const [file, bytes] of [
        [`media/posts/${post}/${remoteId}.avif`, remote], [`media/posts/${post}/${legacyId}.avif`, legacy],
        [`media/drafts/${draft.id}/${draftedId}.avif`, drafted], [`media/${avatarKey}`, avatar],
      ]) {
        assert.ok(files[file], file);
        assert.deepEqual(Buffer.from(files[file]), bytes, file);
        assert.equal((await sharp(files[file]).metadata()).width, 12);
      }
      assert.deepEqual(Buffer.from(files[`media/${voiceKey}`]), sound);
      const index = Object.fromEntries(json(files, "media.json").map((item) => [item.file, item.status]));
      assert.equal(index[`media/${goneKey}`], "missing");
      assert.equal(index[`media/posts/${illegalPost}/${illegalId}.avif`], "withheld");
      assert.equal(files[`media/posts/${illegalPost}/${illegalId}.avif`], undefined);
      assert.ok(Object.entries(files).every(([, body]) => body.length > 0));
      assert.equal(json(files, "profile.json").handle, "alice");
      assert.match(json(files, "profile.json").created_at, /^\d{4}-\d\d-\d\dT[\d:.]+\+00:00$/);
      assert.equal(json(files, "feed_events.json").length, 1203);
      assert.deepEqual(json(files, "account_changes_by_staff.json").map((row) => row.action), ["approveUser"]);
      assert.equal(json(files, "flagged_uploads.json")[0].filename, "beach.jpg");
      const everything = Object.entries(files).filter(([file]) => !file.startsWith("media/")).map(([, body]) => strFromU8(body)).join("\n");
      assert.doesNotMatch(everything, /secret_staff|secret report|suspectedCsam|escalateReport/);
      const readme = strFromU8(files["README.txt"]);
      assert.match(readme, /Art\. 15 Abs\. 4 DSGVO/);
      assert.match(readme, /Test Operator/);
      assert.match(readme, /privacy@example\.test/);
    });

    await t.test("stored archives are encrypted, tamper-proof and only for their owner", async () => {
      const [key] = archives();
      const stored = objects.get(key);
      assert.equal(stored.includes("alice"), false);
      assert.equal(stored.includes("PK\u0003\u0004"), false);
      const { download: { id } } = await state(alice);
      assert.equal((await call(bob, "GET", `exports/${id}/files/1`)).status, 404);
      assert.equal((await call(bob, "DELETE", `exports/${id}`)).status, 404);
      assert.equal((await call(null, "GET", `exports/${id}/files/1`)).status, 401);
      assert.equal((await call(alice, "GET", `exports/${id}/files/2`)).status, 404);
      assert.equal((await call(alice, "GET", "exports/nope/files/1")).status, 404);
      const response = await call(alice, "GET", `exports/${id}/files/1`);
      assert.equal(response.headers.get("cache-control"), "no-store");
      assert.match(response.headers.get("content-disposition"), /^attachment; filename="ysocial-alice-[\d-]{10}\.zip"$/);
      await response.arrayBuffer();
      const broken = Buffer.from(stored);
      broken[100] ^= 1;
      objects.set(key, broken);
      assert.equal((await call(alice, "GET", `exports/${id}/files/1`)).status, 503);
      objects.set(key, stored);
      assert.equal((await call(alice, "GET", "export")).status, 200);
      assert.equal(await sweepUnusedMedia(false), 0);
      const orphan = `data-exports/${randomUUID()}.bin`;
      objects.set(orphan, Buffer.from("orphan"));
      assert.equal(await sweepUnusedMedia(false), 1);
      objects.delete(orphan);
    });

    await t.test("a new request is allowed after 24 hours and replaces the old archive", async () => {
      const refused = await call(alice, "POST", "exports");
      assert.equal(refused.status, 429);
      assert.equal((await refused.json()).error, "export_rate_limited");
      assert.ok(Number(refused.headers.get("retry-after")) > 23 * 3600);
      await query("UPDATE users SET last_export_at = now() - interval '24 hours' WHERE id = $1", [alice.id]);
      const [old] = archives();
      const queued = await request(alice);
      assert.equal(queued.status, "queued");
      assert.ok(queued.download);
      assert.equal(await processDataExport(), true);
      await flushMediaDeletions();
      assert.equal(archives().length, 1);
      assert.notEqual(archives()[0], old);
    });

    await t.test("staging only waits a minute between requests", async () => {
      env.STAGING_LOGIN = true;
      try {
        const refused = await call(alice, "POST", "exports");
        assert.equal(refused.status, 429);
        assert.ok(Number(refused.headers.get("retry-after")) <= 60);
        await query("UPDATE users SET last_export_at = now() - interval '1 minute' WHERE id = $1", [alice.id]);
        assert.equal((await request(alice)).status, "queued");
        assert.equal(await processDataExport(), true);
        await flushMediaDeletions();
      } finally {
        env.STAGING_LOGIN = false;
      }
    });

    await t.test("large accounts get several archives that are complete together", async () => {
      await again(alice);
      await request(alice);
      const big = randomBytes(11 * 1024 * 1024);
      const bigId = await image(post, null, big);
      await processDataExport({ partBytes: 1024 * 1024 });
      await flushMediaDeletions();
      const { download: ready } = await state(alice);
      assert.ok(ready.files.length >= 2);
      const parts = [];
      for (const { part, bytes } of ready.files) {
        const response = await call(alice, "GET", `exports/${ready.id}/files/${part}`);
        assert.match(response.headers.get("content-disposition"), new RegExp(`-part-${part}-of-${ready.files.length}\\.zip`));
        const body = new Uint8Array(await response.arrayBuffer());
        assert.equal(body.length, bytes);
        parts.push(unzipSync(body));
      }
      const files = Object.assign({}, ...parts);
      assert.deepEqual(Buffer.from(files[`media/posts/${post}/${bigId}.avif`]), big);
      for (const item of json(files, "media.json")) assert.equal(item.status === "included", item.file in files, item.file);
      assert.equal((await call(alice, "GET", "export")).status, 409);
      await query("DELETE FROM post_images WHERE id = $1", [bigId]);
    });

    await t.test("a stalled worker cannot publish over its replacement", async () => {
      await again(alice);
      await request(alice);
      let release;
      let paused;
      const reached = new Promise((resolve) => { paused = resolve; });
      const blocked = new Promise((resolve) => { release = resolve; });
      let first = true;
      onGet = async (_request, key) => {
        if (!first || !key.startsWith("post-images/")) return;
        first = false;
        paused();
        await blocked;
      };
      const stalled = processDataExport();
      await reached;
      assert.equal((await state(alice)).status, "running");
      assert.equal(await processDataExport(), false);
      await query("UPDATE data_exports SET lease_until = now() - interval '1 second' WHERE status = 'running'");
      assert.equal(await processDataExport(), true);
      const { download: winner } = await state(alice);
      release();
      await stalled;
      onGet = () => {};
      assert.deepEqual((await state(alice)).download, winner);
      await flushMediaDeletions();
      assert.equal(archives().length, 1);
      assert.equal(uploads.size, 0);
      await download(alice);
    });

    await t.test("a shutdown hands the job back without counting an attempt", async () => {
      await again(alice);
      await request(alice);
      const stop = new AbortController();
      onGet = () => stop.abort();
      await processDataExport({ stop: stop.signal });
      onGet = () => {};
      const [job] = await query("SELECT attempts, run_at <= now() AS due FROM data_exports WHERE status = 'queued'");
      assert.deepEqual(job, { attempts: 0, due: true });
      assert.equal(uploads.size, 0);
      await processDataExport();
      assert.equal((await state(alice)).status, "ready");
    });

    await t.test("repeated failures end as failed and allow a new request at once", async () => {
      await request(bob);
      onPut = (_request, key) => {
        if (key.startsWith("data-exports/")) throw new Error("Simulated outage");
      };
      await query("UPDATE data_exports SET attempts = 4 WHERE status = 'queued'");
      await processDataExport();
      onPut = () => {};
      const failed = await state(bob);
      assert.deepEqual([failed.status, failed.nextRequestAt], ["failed", null]);
      assert.equal((await request(bob)).status, "queued");
      await query("UPDATE data_exports SET status = 'running', attempts = 5, lease = gen_random_uuid(), lease_until = now() - interval '1 second' WHERE status = 'queued'");
      assert.equal(await processDataExport(), true);
      assert.equal((await state(bob)).status, "failed");
    });

    await t.test("an unreadable file does not block the last attempt", async () => {
      await again(alice);
      await request(alice);
      await query("UPDATE data_exports SET attempts = 4 WHERE status = 'queued'");
      objects.set(voiceKey, Buffer.alloc(0));
      await processDataExport();
      objects.set(voiceKey, sound);
      const files = await download(alice);
      assert.equal(json(files, "media.json").find((item) => item.file === `media/${voiceKey}`).status, "unreadable");
    });

    await t.test("banned accounts and old clients keep their right of access", async () => {
      await query("UPDATE users SET banned_at = now(), ban_reason = 'x' WHERE id = $1", [bob.id]);
      const first = await call(bob, "GET", "export");
      assert.equal(first.status, 429);
      assert.equal((await state(bob)).status, "queued");
      await processDataExport();
      const response = await call(bob, "GET", "export");
      assert.equal(response.status, 200);
      assert.equal(json(unzipSync(new Uint8Array(await response.arrayBuffer())), "profile.json").ban_reason, "x");
    });

    await t.test("processes on several machines share the queue without overlap", async () => {
      const crowd = await Promise.all(Array.from({ length: 12 }, (_, index) => account(`crowd_${index}`)));
      await Promise.all(crowd.map(request));
      await query("CREATE TABLE claims (at timestamptz, running int, export_id uuid)");
      await query(`CREATE FUNCTION note_claim() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
        INSERT INTO claims SELECT clock_timestamp(), count(*), NEW.id FROM data_exports WHERE status = 'running'; RETURN NEW; END $$`);
      await query("CREATE TRIGGER note_claim AFTER UPDATE ON data_exports FOR EACH ROW WHEN (OLD.status = 'queued' AND NEW.status = 'running') EXECUTE FUNCTION note_claim()");
      const workers = Array.from({ length: 3 }, () => fork(fileURLToPath(new URL("./helpers/export-worker.mjs", import.meta.url)), {
        env: { ...process.env, DATABASE_URL: url.href, DATA_EXPORT_CONCURRENCY: "2" },
      }));
      const codes = await Promise.all(workers.map(async (worker) => (await once(worker, "exit"))[0]));
      assert.deepEqual(codes, [0, 0, 0]);
      const claims = await query("SELECT running, export_id FROM claims");
      assert.equal(claims.length, 12);
      assert.equal(new Set(claims.map((claim) => claim.export_id)).size, 12);
      assert.ok(claims.every((claim) => claim.running <= 2));
      const [{ total }] = await query("SELECT count(*)::int AS total FROM data_exports e JOIN users u ON u.id = e.user_id WHERE u.handle LIKE 'crowd%' AND e.status = 'ready'");
      assert.equal(total, 12);
    });

    await t.test("archives disappear on delete, expiry and account removal", async () => {
      await flushMediaDeletions();
      assert.equal(archives().length, 2);
      const { download: own } = await state(alice);
      assert.equal((await call(alice, "DELETE", `exports/${own.id}`, "https://evil.invalid")).status, 403);
      assert.equal((await call(alice, "DELETE", `exports/${own.id}`)).status, 204);
      assert.equal((await state(alice)).status, "expired");
      assert.equal((await call(alice, "GET", `exports/${own.id}/files/1`)).status, 404);
      await query("UPDATE data_exports SET expires_at = now() WHERE user_id = $1 AND status = 'ready'", [bob.id]);
      assert.equal((await state(bob)).download, null);
      assert.equal(await expireExports(database.db), 1);
      await flushMediaDeletions();
      assert.equal(archives().length, 0);
      assert.equal((await query("SELECT count(*)::int AS total FROM data_exports WHERE status = 'expired' AND encrypted_key IS NOT NULL"))[0].total, 0);

      await again(alice);
      await request(alice);
      await processDataExport();
      assert.equal(archives().length, 1);
      await query("DELETE FROM users WHERE id = $1", [alice.id]);
      await flushMediaDeletions();
      assert.equal(archives().length, 0);
      assert.equal((await query("SELECT count(*)::int AS total FROM data_exports WHERE user_id = $1", [alice.id]))[0].total, 0);

      await query("UPDATE data_exports SET requested_at = now() - interval '13 months' WHERE user_id = $1", [bob.id]);
      assert.ok((await runRetention()).data_exports >= 1);
    });
  } finally {
    server?.close();
    server?.closeAllConnections();
    await database?.pool.end().catch(() => undefined);
    await admin.query(`DROP DATABASE IF EXISTS ${name} WITH (FORCE)`).catch(() => undefined);
    await admin.end();
  }
});
