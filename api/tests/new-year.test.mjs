import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { once } from "node:events";
import test from "node:test";
import { fileURLToPath } from "node:url";
import { config } from "dotenv";
import { migrate } from "drizzle-orm/node-postgres/migrator";
import pg from "pg";

config({ path: new URL("../.env", import.meta.url), quiet: true });

const berlin = (local) => Date.parse(`${local}+01:00`);
const design = { length: "long", shape: "hat", color: "pink", trail: "stars" };

test("rockets are built, locked and shown by the server's clock", async (t) => {
  const connection = new pg.Pool({ connectionString: process.env.DATABASE_URL });
  const name = `ysocial_new_year_test_${randomUUID().replaceAll("-", "")}`;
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
    });
    database = await import("../src/db/index.ts");
    const { app } = await import("../src/app.ts");
    const { hash } = await import("../src/auth/secrets.ts");
    const { explosionFor, explosionOdds } = await import("../src/new-year.ts");
    await migrate(database.db, { migrationsFolder: fileURLToPath(new URL("../drizzle", import.meta.url)) });
    const query = (text, values) => database.pool.query(text, values);

    async function account(handle, approved = true) {
      const { rows: [user] } = await query("INSERT INTO users (handle, role, approved_at) VALUES ($1, 'user', $2) RETURNING id", [handle, approved ? new Date() : null]);
      const { rows: [identity] } = await query("INSERT INTO auth_identities (issuer, subject, user_id) VALUES ('https://test.invalid', $1, $2) RETURNING id", [handle, user.id]);
      const token = randomUUID();
      await query("INSERT INTO auth_sessions (token_hash, identity_id, encrypted_tokens, refresh_after, expires_at) VALUES ($1, $2, 'unused', '2099-01-01', '2099-01-02')", [hash(token), identity.id]);
      return { id: user.id, cookie: `session=${token}` };
    }
    const launch = (userId, explosion = "burst", year = 2026) =>
      query("INSERT INTO new_year_rockets (year, user_id, length, shape, color, trail, explosion) VALUES ($1, $2, 'short', 'bulb', 'gold', 'sparks', $3)", [year, userId, explosion]);
    const follow = (a, b) => query("INSERT INTO user_follows (follower_id, following_id) VALUES ($1, $2)", [a, b]);

    const [alice, bob, blocked, banned, waiting] = [await account("alice"), await account("bob"), await account("blocked"), await account("banned"), await account("waiting", false)];
    server = app.listen(0, "127.0.0.1");
    await once(server, "listening");
    const base = `http://127.0.0.1:${server.address().port}`;
    const call = async (who, method, path, body, origin = "http://localhost:3000") => {
      const response = await fetch(`${base}/api/new-year${path}`, {
        method,
        headers: { Cookie: who.cookie, Origin: origin, "Content-Type": "application/json" },
        body: body ? JSON.stringify(body) : undefined,
      });
      const text = await response.text();
      return { status: response.status, body: text ? JSON.parse(text) : null };
    };
    t.mock.timers.enable({ apis: ["Date"], now: berlin("2026-12-26T23:59:59") });
    const at = (local) => t.mock.timers.setTime(berlin(local));
    const explosionOf = async (who) => (await query("SELECT explosion FROM new_year_rockets WHERE user_id = $1", [who.id])).rows[0]?.explosion;

    await t.test("the builder opens on December 27", async () => {
      assert.deepEqual((await call(alice, "GET", "/rocket")).body, { rocket: null, open: false, invited: true });
      assert.equal((await call(alice, "PUT", "/rocket", design)).body.error, "rocket_locked");
      at("2026-12-27T00:00:00");
      assert.deepEqual((await call(alice, "GET", "/rocket")).body, { rocket: null, open: true, invited: false });
      assert.equal((await call(alice, "POST", "/invite")).status, 200);
      assert.equal((await call(alice, "POST", "/invite")).status, 200);
      assert.equal((await call(alice, "GET", "/rocket")).body.invited, true);
    });

    await t.test("only valid designs from approved people are saved", async () => {
      assert.equal((await call(alice, "PUT", "/rocket", { ...design, color: "black" })).status, 400);
      assert.equal((await call(alice, "PUT", "/rocket", { ...design, explosion: "cat" })).status, 400);
      assert.equal((await call(alice, "PUT", "/rocket", design, "https://evil.example")).status, 403);
      assert.equal((await call(waiting, "PUT", "/rocket", design)).status, 403);
      assert.equal((await fetch(`${base}/api/new-year/rocket`)).status, 401);
    });

    await t.test("editing never rolls the explosion again", async () => {
      const first = await Promise.all(Array.from({ length: 5 }, () => call(alice, "PUT", "/rocket", design)));
      assert.ok(first.every(({ status, body }) => status === 200 && !("explosion" in body)));
      for (const rare of ["cat", "willow"]) {
        await query("UPDATE new_year_rockets SET explosion = $1 WHERE user_id = $2", [rare, alice.id]);
        for (const color of ["gold", "green", "white", "coral"]) await call(alice, "PUT", "/rocket", { ...design, color });
        assert.equal(await explosionOf(alice), rare);
      }
      assert.deepEqual((await call(alice, "GET", "/rocket")).body, { rocket: { ...design, color: "coral" }, open: true, invited: true });
    });

    await t.test("rockets lock at 23:55", async () => {
      at("2026-12-31T23:54:59");
      assert.equal((await call(alice, "PUT", "/rocket", design)).status, 200);
      at("2026-12-31T23:55:00");
      assert.equal((await call(alice, "PUT", "/rocket", { ...design, color: "gold" })).status, 409);
      assert.equal((await call(alice, "GET", "/rocket")).body.open, false);
    });

    await t.test("the show opens at midnight and shows who built one", async () => {
      at("2026-12-31T23:59:59");
      assert.equal((await call(alice, "GET", "/show")).body.error, "new_year_show_closed");
      at("2027-01-01T00:00:00");
      await query("INSERT INTO user_blocks (blocker_id, blocked_id) VALUES ($1, $2)", [blocked.id, alice.id]);
      await query("UPDATE users SET banned_at = now() WHERE id = $1", [banned.id]);
      for (const who of [blocked, banned, waiting]) await launch(who.id);
      const lastYear = await account("lastyear");
      await launch(lastYear.id, "cat", 2025);
      assert.deepEqual((await call(alice, "GET", "/show")).body, { own: { handle: "alice", rocket: design, explosion: "willow" }, others: [] });
      const guest = (await call(bob, "GET", "/show")).body;
      assert.equal(guest.own.explosion, "burst");
      assert.deepEqual(guest.others.map(({ handle }) => handle).sort(), ["alice", "blocked"]);
    });

    await t.test("more than 40 rockets leaves only mutuals", async () => {
      const { rows } = await query("INSERT INTO users (handle, role, approved_at) SELECT 'guest' || n, 'user', now() FROM generate_series(1, 39) n RETURNING id");
      for (const { id } of rows) await launch(id);
      assert.equal((await call(alice, "GET", "/show")).body.others.length, 39);
      await launch(bob.id, "heart");
      await follow(alice.id, bob.id);
      await follow(alice.id, rows[0].id);
      assert.deepEqual((await call(alice, "GET", "/show")).body.others, []);
      await follow(bob.id, alice.id);
      assert.deepEqual((await call(alice, "GET", "/show")).body.others.map(({ handle, explosion }) => [handle, explosion]), [["bob", "heart"]]);
      const { rows: more } = await query("INSERT INTO users (handle, role, approved_at) SELECT 'friend' || n, 'user', now() FROM generate_series(1, 45) n RETURNING id");
      for (const { id } of more) { await launch(id); await follow(alice.id, id); await follow(id, alice.id); }
      assert.equal((await call(alice, "GET", "/show")).body.others.length, 39);
      at("2027-01-02T00:00:00");
      assert.equal((await call(alice, "GET", "/show")).status, 409);
    });

    await t.test("explosions get rarer from burst to cat", () => {
      const counts = {};
      for (let ticket = 0; ticket < 100; ticket++) counts[explosionFor(ticket)] = (counts[explosionFor(ticket)] ?? 0) + 1;
      assert.deepEqual(Object.entries(counts), explosionOdds.map(([explosion, share]) => [explosion, share]));
      assert.deepEqual(Object.keys(counts), ["burst", "willow", "heart", "cat"]);
    });
  } finally {
    t.mock.timers.reset();
    server?.close();
    await database?.pool.end();
    await connection.query(`DROP DATABASE IF EXISTS ${name} WITH (FORCE)`);
    await connection.end();
  }
});
