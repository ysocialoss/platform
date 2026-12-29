import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { randomUUID } from "node:crypto";
import { once } from "node:events";
import test from "node:test";
import { fileURLToPath } from "node:url";
import { config } from "dotenv";
import { migrate } from "drizzle-orm/node-postgres/migrator";
import pg from "pg";

config({ path: new URL("../.env", import.meta.url), quiet: true });

const password = "staging-persona-password";

const loadConfig = (env) => spawnSync(process.execPath, ["-e", "await import('./src/config.ts')"], {
  cwd: fileURLToPath(new URL("..", import.meta.url)),
  env: { ...process.env, NODE_ENV: "production", SESSION_ENCRYPTION_KEY: "a".repeat(64), ...env },
  encoding: "utf8",
});

test("staging refuses production origins", () => {
  const result = loadConfig({ STAGING_LOGIN: "true", APP_ORIGIN: "https://ysocial.cc" });
  assert.notEqual(result.status, 0);
  assert.match(result.stderr, /STAGING_LOGIN is not allowed on a production origin/);
});

test("a custom R2 endpoint is refused on production origins", () => {
  const storage = {
    STAGING_LOGIN: "false",
    R2_ACCOUNT_ID: "0".repeat(32),
    R2_BUCKET: "local-media",
    R2_ACCESS_KEY_ID: "key",
    R2_SECRET_ACCESS_KEY: "secret",
    R2_ENDPOINT: "http://localhost:9000",
  };
  const elsewhere = { APP_ORIGIN: "https://web.staging.test", ADMIN_ORIGIN: "https://admin.staging.test" };
  for (const production of [{ APP_ORIGIN: "https://ysocial.cc" }, { ADMIN_ORIGIN: "https://admin.ysocial.cc" }]) {
    const result = loadConfig({ ...storage, ...elsewhere, ...production });
    assert.notEqual(result.status, 0);
    assert.match(result.stderr, /R2_ENDPOINT is not allowed on a production origin/);
  }
  const allowed = loadConfig({ ...storage, ...elsewhere });
  assert.equal(allowed.status, 0, allowed.stderr);
});

test("staging seed and persona login", async (t) => {
  const connection = new pg.Pool({ connectionString: process.env.DATABASE_URL });
  const name = `ysocial_staging_test_${randomUUID().replaceAll("-", "")}`;
  const url = new URL(process.env.DATABASE_URL);
  url.pathname = `/${name}`;
  let database;
  let server;
  try {
    await connection.query(`CREATE DATABASE ${name}`);
    Object.assign(process.env, {
      DATABASE_URL: url.href,
      NODE_ENV: "development",
      APP_ORIGIN: "http://localhost:3000",
      ADMIN_ORIGIN: "http://localhost:3200",
      SESSION_ENCRYPTION_KEY: "a".repeat(64),
      STAGING_LOGIN: "true",
      SEED_PASSWORD_CREATOR: password,
      SEED_PASSWORD_NEWBIE: password,
      SEED_PASSWORD_ADMIN: password,
      SEED_PASSWORD_SUSPENDED: password,
    });
    database = await import("../src/db/index.ts");
    const { app } = await import("../src/app.ts");
    const { seed, resetSchema, seededWith, markSeeded } = await import("../src/staging/seed.ts");
    const migrationsFolder = fileURLToPath(new URL("../drizzle", import.meta.url));
    const client = await database.pool.connect();
    const counts = async () => (await client.query(`SELECT
      (SELECT count(*)::int FROM users) AS users, (SELECT count(*)::int FROM posts) AS posts,
      (SELECT count(*)::int FROM reports WHERE status = 'open') AS reports,
      (SELECT count(*)::int FROM notifications) AS notifications,
      (SELECT string_agg(content, '|' ORDER BY content, created_at) FROM posts) AS content`)).rows[0];
    let first;
    try {
      await migrate(database.createDatabase(client), { migrationsFolder });
      await seed(client, "standard", new Date("2026-12-01T00:00:00Z"));
      first = await counts();
      assert.equal(first.users, 38);
      assert.ok(first.posts > 400);
      assert.equal(first.reports, 3);
      assert.ok(first.notifications > 0);
      assert.equal(await seededWith(client, "1"), false);
      await markSeeded(client, "1", "standard");
      assert.equal(await seededWith(client, "1"), true);
      await resetSchema(client);
      assert.equal(await seededWith(client, "1"), true);
      assert.equal(await seededWith(client, "2"), false);
      await migrate(database.createDatabase(client), { migrationsFolder });
      await seed(client, "standard", new Date("2026-12-01T00:00:00Z"));
      assert.deepEqual(await counts(), first);
    } finally {
      client.release();
    }

    server = app.listen(0, "127.0.0.1");
    await once(server, "listening");
    const base = `http://127.0.0.1:${server.address().port}`;
    const fetchHttp = globalThis.fetch;
    const providerCalls = [];
    t.mock.method(globalThis, "fetch", async (input, options) => {
      if (!String(input).startsWith(base)) {
        providerCalls.push(String(input));
        return new Response(null, { status: 503 });
      }
      return fetchHttp(input, options);
    });
    const login = (body, origin = "http://localhost:3000") => fetch(`${base}/auth/staging/login`, {
      method: "POST",
      headers: { "Content-Type": "application/json", ...(origin ? { Origin: origin } : {}) },
      body: JSON.stringify(body),
    });

    const listed = await (await fetch(`${base}/auth/staging/personas`)).json();
    assert.deepEqual(listed.personas.map((persona) => persona.name), ["newbie", "creator", "admin", "suspended"]);
    assert.ok(listed.personas.every((persona) => !("password" in persona)));

    assert.equal((await login({ persona: "creator", password: "wrong" })).status, 401);
    assert.equal((await login({ persona: "popular", password })).status, 401);
    assert.equal((await login({ persona: "creator", password }, "https://evil.test")).status, 403);

    const web = await login({ persona: "creator", password });
    assert.equal(web.status, 200);
    const cookie = web.headers.get("set-cookie").split(";")[0];
    const me = await (await fetch(`${base}/auth/me`, { headers: { Cookie: cookie } })).json();
    assert.equal(me.authenticated, true);
    assert.equal(me.user.handle, "creator");

    const newbie = await (await login({ persona: "newbie", password })).json();
    assert.equal(newbie.needsOnboarding, true);

    const admin = await login({ persona: "admin", password, client: "admin" }, "http://localhost:3200");
    assert.equal(admin.status, 200);
    const adminCookie = admin.headers.get("set-cookie").split(";")[0];
    const adminMe = await (await fetch(`${base}/auth/me`, { headers: { Cookie: adminCookie } })).json();
    assert.equal(adminMe.user.role, "admin");

    const app_ = await login({ persona: "suspended", password, client: "app" }, null);
    assert.equal(app_.status, 200);
    const { token } = await app_.json();
    const appMe = await (await fetch(`${base}/auth/me`, { headers: { Authorization: `Bearer ${token}` } })).json();
    assert.ok(appMe.ban);

    const logout = await fetch(`${base}/auth/logout`, { method: "POST", headers: { Cookie: cookie, Origin: "http://localhost:3000" } });
    assert.equal(logout.status, 204);
    assert.deepEqual(providerCalls, []);
  } finally {
    server?.close();
    await database?.pool.end();
    await connection.query(`DROP DATABASE IF EXISTS ${name} WITH (FORCE)`);
    await connection.end();
  }
});
