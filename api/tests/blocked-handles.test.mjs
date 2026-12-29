import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { once } from "node:events";
import test from "node:test";
import { fileURLToPath } from "node:url";
import { config } from "dotenv";
import { migrate } from "drizzle-orm/node-postgres/migrator";
import pg from "pg";

config({ path: new URL("../.env", import.meta.url), quiet: true });

test("blocked handles look taken, and only an admin can assign them", async () => {
  const connection = new pg.Pool({ connectionString: process.env.DATABASE_URL });
  const name = `ysocial_blocked_handles_test_${randomUUID().replaceAll("-", "")}`;
  const url = new URL(process.env.DATABASE_URL);
  url.pathname = `/${name}`;
  const appOrigin = "http://localhost:3000";
  const adminOrigin = "http://localhost:3200";
  let database;
  let server;
  try {
    await connection.query(`CREATE DATABASE ${name}`);
    Object.assign(process.env, {
      DATABASE_URL: url.href,
      NODE_ENV: "development",
      APP_ORIGIN: appOrigin,
      ADMIN_ORIGIN: adminOrigin,
      SESSION_ENCRYPTION_KEY: "a".repeat(64),
    });
    database = await import("../src/db/index.ts");
    const { app } = await import("../src/app.ts");
    const { hash } = await import("../src/auth/secrets.ts");
    const { isBlockedHandle } = await import("../src/blocked-handles.ts");
    await migrate(database.db, { migrationsFolder: fileURLToPath(new URL("../drizzle", import.meta.url)) });

    for (const handle of ["admin", "help", "support", "ad_min", "_support_", "no_reply", "noreply",
      "admins", "mods", "moderators", "support_team", "supportteam",
      "ysocial", "ysocial_support", "ysocial_admin", "real_ysocial", "the_ysocial", "y_social"])
      assert.equal(isBlockedHandle(handle), true, handle);
    for (const handle of ["adminjane", "helpful", "admin1", "alice"])
      assert.equal(isBlockedHandle(handle), false, handle);

    async function session(subject, userId = null) {
      const { rows: [identity] } = await database.pool.query(
        "INSERT INTO auth_identities (issuer, subject, user_id) VALUES ('https://test.invalid', $1, $2) RETURNING id",
        [subject, userId],
      );
      const token = randomUUID();
      await database.pool.query(
        "INSERT INTO auth_sessions (token_hash, identity_id, encrypted_tokens, refresh_after, expires_at) VALUES ($1, $2, 'unused', now() + interval '1 day', now() + interval '2 days')",
        [hash(token), identity.id],
      );
      return token;
    }
    async function account(handle, role = "user") {
      const { rows: [user] } = await database.pool.query(
        "INSERT INTO users (handle, role, approved_at) VALUES ($1, $2, now()) RETURNING id",
        [handle, role],
      );
      return { id: user.id, token: await session(handle, user.id) };
    }
    const handleOf = async ({ id }) =>
      (await database.pool.query("SELECT handle FROM users WHERE id = $1", [id])).rows[0].handle;

    const boss = await account("boss", "admin");
    const mod = await account("helper_mod", "moderator");
    const alice = await account("alice");
    const bob = await account("bob");
    const legacy = await account("staff");
    server = app.listen(0, "127.0.0.1");
    await once(server, "listening");
    const base = `http://127.0.0.1:${server.address().port}`;

    const call = (token, method, path, body, { origin = appOrigin, headers } = {}) => fetch(base + path, {
      method,
      headers: {
        ...(token ? { Cookie: `session=${token}` } : {}),
        Origin: origin,
        ...(body ? { "Content-Type": "application/json" } : {}),
        ...headers,
      },
      body: body ? JSON.stringify(body) : undefined,
    });
    const taken = async (response) => {
      assert.equal(response.status, 409);
      assert.deepEqual(await response.json(), { error: "Handle is already taken" });
    };
    const available = async (handle, token) =>
      (await (await call(token, "GET", `/api/profiles/${handle}/availability`)).json()).available;
    const rename = (who, target, value, options = {}) =>
      call(who.token, "PATCH", `/api/admin/users/${target.id}/profile`, {
        action: "changeUsername", value, ground: { type: "terms", ref: "5.7", facts: "Test decision" },
      }, { origin: adminOrigin, ...options });

    const newcomer = await session("newcomer");
    const signUp = (handle, displayName) => call(newcomer, "POST", "/auth/profile",
      { handle, displayName, acceptTerms: true, ageConfirmed: true });
    for (const handle of ["admin", "ad_min", "_support"]) {
      await taken(await signUp(handle));
      assert.equal(await available(handle), false, handle);
      assert.equal(await available(handle, newcomer), false, handle);
    }
    const created = await signUp("adminjane", "Admin");
    assert.equal(created.status, 201);
    assert.equal((await created.json()).user.displayName, "Admin");

    for (const who of [alice, mod, boss]) {
      await taken(await call(who.token, "PATCH", "/api/profiles/me", { handle: "support", bio: "not saved" }));
      assert.equal(await available("support", who.token), false);
    }
    assert.equal(await handleOf(alice), "alice");
    const renamedSelf = await call(alice.token, "PATCH", "/api/profiles/me", { displayName: "Support" });
    assert.equal(renamedSelf.status, 200);

    assert.equal(await available("staff", legacy.token), true);
    const saved = await call(legacy.token, "PATCH", "/api/profiles/me", { handle: "staff", bio: "Hello" });
    assert.equal(saved.status, 200);
    assert.equal((await saved.json()).bio, "Hello");

    for (const who of [alice, mod]) {
      assert.equal((await rename(who, who, "support")).status, 403);
    }
    assert.equal((await rename(boss, alice, "support", { origin: appOrigin })).status, 403);
    assert.equal((await rename(boss, alice, "support", {
      headers: { Cookie: "", Authorization: `Bearer ${boss.token}` },
    })).status, 401);
    const claims = await call(alice.token, "PATCH", "/api/profiles/me", { handle: "support", role: "admin" });
    assert.equal(claims.status, 400);
    await taken(await call(alice.token, "PATCH", "/api/profiles/me", { handle: "support" }, {
      headers: { "X-Role": "admin", "X-Admin-Override": "true" },
    }));
    assert.equal(await handleOf(alice), "alice");
    assert.equal(await handleOf(mod), "helper_mod");

    assert.equal((await rename(boss, alice, "support")).status, 200);
    assert.equal(await handleOf(alice), "support");
    await taken(await rename(boss, bob, "support"));
    assert.equal((await rename(boss, alice, "alice")).status, 200);
    assert.equal(await available("support", alice.token), false);
    await taken(await call(alice.token, "PATCH", "/api/profiles/me", { handle: "support" }));
    assert.equal((await rename(boss, bob, "support")).status, 200);
    assert.equal(await handleOf(bob), "support");
    const shown = await (await call(null, "GET", "/api/profiles/support")).json();
    assert.equal(shown.profile.id, bob.id);
    assert.equal((await rename(boss, boss, "admin")).status, 200);

    assert.equal((await call(alice.token, "PATCH", "/api/profiles/me", { handle: "alice_new" })).status, 200);
    await taken(await rename(boss, bob, "alice"));
  } finally {
    if (server) await new Promise((resolve) => server.close(resolve));
    if (database) await database.pool.end();
    await connection.query(`DROP DATABASE IF EXISTS ${name} WITH (FORCE)`);
    await connection.end();
  }
});
