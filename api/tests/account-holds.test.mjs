import assert from "node:assert/strict";
import { readdir, readFile } from "node:fs/promises";
import test from "node:test";
import pg from "pg";
import { migrationsFolder, withApi, withDatabase } from "./helpers/api.mjs";

test("the migration lets everyone on the waitlist in", () => withDatabase(async (databaseUrl) => {
  const pool = new pg.Pool({ connectionString: databaseUrl });
  try {
    const files = (await readdir(migrationsFolder)).filter((file) => file.endsWith(".sql")).sort();
    const target = files.findIndex((file) => file.startsWith("0118_"));
    const run = async (file) => {
      await pool.query(`BEGIN; ${await readFile(`${migrationsFolder}/${file}`, "utf8")}; COMMIT`);
    };
    for (const file of files.slice(0, target)) await run(file);
    const { rows: before } = await pool.query(`INSERT INTO users (handle, approved_at, banned_at) VALUES
      ('settled', '2026-01-01', NULL), ('waiting', NULL, NULL), ('banned', NULL, now()) RETURNING id, handle`);
    const id = (handle) => before.find((user) => user.handle === handle).id;
    await pool.query(`INSERT INTO invites (code, inviter_id, expires_at, redeemed_by, redeemed_at) VALUES
      ('redeemed00000000', $1, now(), $2, '2026-02-01'), ('open000000000000', $1, now() + interval '3 days', NULL, NULL)`, [id("settled"), id("waiting")]);
    await run(files[target]);
    const { rows } = await pool.query(`SELECT handle, approved_at IS NOT NULL AS approved, new_until > now() AS new, banned_at IS NOT NULL AS banned, held_at
      FROM users ORDER BY handle`);
    assert.deepEqual(rows, [
      { handle: "banned", approved: true, new: true, banned: true, held_at: null },
      { handle: "settled", approved: true, new: null, banned: false, held_at: null },
      { handle: "waiting", approved: true, new: true, banned: false, held_at: null },
    ]);
    assert.deepEqual((await pool.query("SELECT user_id, inviter_id FROM referrals")).rows, [{ user_id: id("waiting"), inviter_id: id("settled") }]);
    const { rows: [fresh] } = await pool.query(`INSERT INTO users (handle) VALUES ('fresh')
      RETURNING approved_at IS NOT NULL AS approved, new_until BETWEEN now() + interval '71 hours' AND now() + interval '73 hours' AS new`);
    assert.deepEqual(fresh, { approved: true, new: true });
  } finally {
    await pool.end();
  }
}));

test("new accounts are limited, flagged and put on hold", (t) => withApi({ RATE_LIMITS_ENABLED: "true" }, async ({ call, member, query, session, signUp, visitor, pool }) => {
  const { limitUser, newAccountPolicies, policies, RateLimitError } = await import("../src/rate-limits.ts");
  const { runRetention } = await import("../src/retention.ts");
  const admin = await member("admin", { role: "admin" });
  const moderator = await member("moderator", { role: "moderator" });
  const alerts = async (who) => (await query("SELECT kind FROM account_alerts WHERE user_id = $1 ORDER BY created_at", [who.id])).rows.map(({ kind }) => kind);
  const onHold = async (who) => (await call(who, "/auth/me")).body.onHold;
  const attempt = async (name, who, now) => {
    try {
      await limitUser(name, who, now);
      return "ok";
    } catch (error) {
      assert.ok(error instanceof RateLimitError);
      return error.code;
    }
  };
  const attempts = async (count, name, who, now) => {
    const results = [];
    for (let n = 0; n < count; n += 1) results.push(await attempt(name, who, now));
    return results;
  };
  const startOfDay = Math.ceil(Date.now() / 86_400_000) * 86_400_000;
  const farAhead = new Date(startOfDay + 3 * 86_400_000);
  t.mock.method(console, "warn", () => {});

  await t.test("the throttle answers 429 and one alert comes from twice the limit, also in parallel", async () => {
    const eager = { ...await member("eager", { isNew: true }), newUntil: farAhead };
    const { limit } = newAccountPolicies.post_create;
    assert.ok((await attempts(limit, "post_create", eager, startOfDay)).every((result) => result === "ok"));
    assert.equal(await attempt("post_create", eager, startOfDay), "new_account_limited");
    assert.deepEqual(await alerts(eager), []);
    await Promise.all(Array.from({ length: limit * 2 }, () => attempt("post_create", eager, startOfDay)));
    assert.deepEqual(await alerts(eager), ["rate_limit"]);
    assert.equal(await attempt("post_create", eager, startOfDay + 600_000), "ok");
  });

  await t.test("the daily block stops further activity and raises one alert", async () => {
    const busy = { ...await member("busy", { isNew: true }), newUntil: farAhead };
    const { limit, windowMs, daily } = newAccountPolicies.dm_conversation;
    for (let window = 0; window < daily / limit; window += 1)
      assert.ok((await attempts(limit, "dm_conversation", busy, startOfDay + window * windowMs)).every((result) => result === "ok"));
    assert.deepEqual(await attempts(2, "dm_conversation", busy, startOfDay + 5 * windowMs), ["new_account_blocked", "new_account_blocked"]);
    assert.deepEqual(await alerts(busy), ["daily_block"]);
    assert.equal(await attempt("dm_conversation", busy, startOfDay + 86_400_000), "ok");
  });

  await t.test("the stricter limits end after 72 hours and never apply to staff", async () => {
    const { limit } = newAccountPolicies.post_create;
    const settled = { ...await member("settled"), newUntil: new Date(startOfDay - 1) };
    assert.ok((await attempts(limit + 1, "post_create", settled, startOfDay)).every((result) => result === "ok"));
    const staff = { ...admin, newUntil: farAhead };
    assert.ok((await attempts(limit + 1, "post_create", staff, startOfDay)).every((result) => result === "ok"));
    await attempts(policies.post_create.limit * 2, "post_create", staff, startOfDay);
    assert.deepEqual(await alerts(staff), []);
    await attempts(policies.post_create.limit * 2, "post_create", settled, startOfDay);
    assert.deepEqual(await alerts(settled), ["rate_limit"]);
  });

  await t.test("three alerts hold a new account, ten an established one", async () => {
    const { raiseAlert } = await import("../src/account-alerts.ts");
    for (const [handle, isNew, threshold] of [["hold_new", true, 3], ["hold_old", false, 10]]) {
      const who = await member(handle, { isNew });
      await raiseAlert(who.id, "referral_burst", "does not count");
      await query("INSERT INTO account_alerts (user_id, kind, created_at) VALUES ($1, 'rate_limit', now() - interval '25 hours')", [who.id]);
      for (let n = 1; n < threshold; n += 1) await raiseAlert(who.id, "rate_limit", "test");
      assert.equal(await onHold(who), false, handle);
      await Promise.all([raiseAlert(who.id, "rate_limit", "test"), raiseAlert(who.id, "rate_limit", "test")]);
      assert.equal(await onHold(who), true, handle);
      const { rows } = await query("SELECT automated_decision FROM moderation_decisions WHERE user_id = $1 AND action = 'hold_account'", [who.id]);
      assert.deepEqual(rows, [{ automated_decision: true }], handle);
    }
    const staff = await member("staff_two", { role: "moderator", isNew: true });
    for (let n = 0; n < 5; n += 1) await raiseAlert(staff.id, "rate_limit", "test");
    assert.deepEqual(await alerts(staff), []);
  });

  await t.test("the same text three times is flagged", async () => {
    const spammer = await member("spammer", { isNew: true });
    for (const content of ["Buy cheap followers at my shop", "@admin buy  cheap followers at MY shop", "buy cheap followers at my shop @moderator", "Buy cheap followers at my shop"])
      assert.equal((await call(spammer, "/api/posts", "POST", { content })).status, 201);
    assert.deepEqual(await alerts(spammer), ["repeated_text"]);
    const polite = await member("polite", { isNew: true });
    for (let n = 0; n < 4; n += 1) assert.equal((await call(polite, "/api/posts", "POST", { content: "Thank you!" })).status, 201);
    assert.deepEqual(await alerts(polite), []);
  });

  await t.test("a held account can read but not write until an admin releases it", async () => {
    const held = await member("held_one", { isNew: true });
    const post = await call(held, "/api/posts", "POST", { content: "Still visible while on hold" });
    const { raiseAlert } = await import("../src/account-alerts.ts");
    for (let n = 0; n < 3; n += 1) await raiseAlert(held.id, "rate_limit", "test");
    const me = (await call(held, "/auth/me")).body;
    assert.deepEqual([me.onHold, me.pendingApproval], [true, true]);
    assert.equal((await call(held, "/api/posts")).status, 200);
    assert.equal((await call(null, `/api/posts/${post.body.post.id}`)).status, 200);
    const refused = await call(held, "/api/posts", "POST", { content: "No" });
    assert.deepEqual([refused.status, refused.body], [403, { error: "account_on_hold" }]);

    const listing = await call(moderator, "/api/admin/accounts?tab=held");
    assert.equal(listing.body.canManage, false);
    const row = listing.body.accounts.find(({ id }) => id === held.id);
    assert.equal(row.alerts.length, 3);
    assert.equal(row.recentPosts[0].content, "Still visible while on hold");
    assert.match(row.holdReason, /3 alerts/);
    assert.equal((await call(held, "/api/admin/accounts")).status, 403);
    assert.equal((await call(moderator, `/api/admin/accounts/${held.id}/release`, "POST")).status, 403);
    assert.equal((await call(admin, `/api/admin/accounts/${held.id}/dismiss-alerts`, "POST")).status, 409);
    for (let n = 0; n < 2; n += 1) assert.equal((await call(admin, `/api/admin/accounts/${held.id}/release`, "POST")).status, 204);
    assert.equal((await query("SELECT 1 FROM moderation_activity WHERE action = 'releaseUser' AND target_id = $1", [held.id])).rowCount, 1);
    assert.equal(await onHold(held), false);
    assert.equal((await call(held, "/api/posts", "POST", { content: "Back again" })).status, 201);
    await raiseAlert(held.id, "rate_limit", "test");
    assert.equal(await onHold(held), false, "alerts from before the release no longer count");
    assert.ok((await call(admin, "/api/admin/accounts?tab=alerts")).body.accounts.some(({ id }) => id === held.id));
    assert.equal((await call(admin, `/api/admin/accounts/${held.id}/dismiss-alerts`, "POST")).status, 204);
    assert.ok(!(await call(admin, "/api/admin/accounts?tab=alerts")).body.accounts.some(({ id }) => id === held.id));
    assert.ok((await call(admin, "/api/admin/accounts?tab=new")).body.accounts.some(({ id }) => id === held.id));
  });

  await t.test("granting an appeal releases the account", async () => {
    const appellant = await member("appellant", { isNew: true });
    const { raiseAlert } = await import("../src/account-alerts.ts");
    for (let n = 0; n < 3; n += 1) await raiseAlert(appellant.id, "rate_limit", "test");
    const { rows: [decision] } = await query("SELECT id FROM moderation_decisions WHERE user_id = $1", [appellant.id]);
    const appeal = await call(appellant, `/api/moderation/decisions/${decision.id}/appeal`, "POST", { text: "I was only answering my friends quickly." });
    assert.ok(appeal.status < 300, JSON.stringify(appeal.body));
    const { rows: [filed] } = await query("SELECT id FROM moderation_appeals WHERE decision_id = $1", [decision.id]);
    const resolve = (who) => call(who, `/api/admin/appeals/${filed.id}/resolve`, "POST", { outcome: "reversed", note: "This was a false alarm." });
    assert.equal((await resolve(moderator)).status, 403);
    const resolved = await resolve(admin);
    assert.ok(resolved.status < 300, JSON.stringify(resolved.body));
    assert.equal(await onHold(appellant), false);
  });

  await t.test("deleting the account does not undo a ban or a hold", async () => {
    for (const [state, column] of [["banned", "banned_at"], ["held", "held_at"]]) {
      const who = await member(`evader_${state}`);
      await query(`UPDATE users SET ${column} = now() WHERE id = $1`, [who.id]);
      assert.equal((await call(who, "/api/profiles/me", "DELETE", { handle: who.handle })).status, 204);
      const { rows: [identity] } = await query("SELECT standing, user_id FROM auth_identities WHERE id = $1", [who.identityId]);
      assert.deepEqual(identity, { standing: state, user_id: null });
      const signInAgain = async () => {
        await query("UPDATE auth_identities SET deleted_at = NULL, username = 'back' WHERE id = $1", [who.identityId]);
        return { token: await session(who.identityId) };
      };
      const back = await signInAgain();
      assert.equal((await call(back, "/auth/me")).body.signup, state === "banned" ? "blocked" : "open");
      assert.equal((await call(back, "/auth/me", "DELETE")).status, 204);
      await query("UPDATE auth_identities SET last_sign_in_at = now() - interval '40 days', deleted_at = NULL, username = 'back' WHERE id = $1", [who.identityId]);
      await runRetention(pool);
      const { rows: [kept] } = await query("SELECT standing, username FROM auth_identities WHERE id = $1", [who.identityId]);
      assert.deepEqual(kept, { standing: state, username: "" });
      const again = await signInAgain();
      const result = await signUp(again, `again_${state}`);
      if (state === "banned") {
        assert.deepEqual([result.status, result.body], [403, { error: "signup_blocked" }]);
        await query("UPDATE auth_identities SET standing_at = now() - interval '13 months' WHERE id = $1", [who.identityId]);
        await runRetention(pool);
        assert.equal((await signUp(again, `again_${state}`)).status, 201);
      } else {
        assert.equal(result.status, 201);
        assert.equal(await onHold(again), true);
      }
    }
  });

  await t.test("admins can pause signups", async () => {
    const guest = await visitor("late");
    const pause = (who, open) => call(who, "/api/admin/features/signups", "PUT", { open });
    assert.equal((await call(moderator, "/api/admin/features/signups")).body.canEdit, false);
    assert.equal((await pause(moderator, false)).status, 403);
    assert.equal((await pause(admin, "no")).status, 400);
    assert.deepEqual((await pause(admin, false)).body, { open: false, canEdit: true });
    assert.equal((await pause(admin, false)).status, 200);
    assert.equal((await call(guest, "/auth/me")).body.signup, "paused");
    assert.deepEqual((await signUp(guest, "late")).body, { error: "signups_paused" });
    assert.equal((await call(await member("existing"), "/api/posts")).status, 200);
    assert.equal((await pause(admin, true)).status, 200);
    assert.equal((await signUp(guest, "late")).status, 201);
    const { rows } = await query("SELECT action FROM moderation_activity WHERE action IN ('pauseSignups', 'openSignups') ORDER BY action");
    assert.deepEqual(rows.map(({ action }) => action), ["openSignups", "pauseSignups"]);
  });

  await t.test("a ban can remove everything the account sent", async () => {
    const spammer = await member("ban_me");
    const friend = await member("ban_friend");
    const insertPost = async (author, content, parent = null) =>
      (await query("INSERT INTO posts (author_id, content, parent_id) VALUES ($1, $2, $3) RETURNING id", [author.id, content, parent])).rows[0].id;
    for (let n = 0; n < 60; n += 1) await insertPost(spammer, `spam ${n}`);
    const thread = await insertPost(spammer, "thread");
    const reply = await insertPost(friend, "a reply worth keeping", thread);
    const other = await insertPost(friend, "someone else's post");
    await query("INSERT INTO post_reposts (user_id, post_id) VALUES ($1, $2)", [spammer.id, other]);
    const [low, high] = [spammer.id, friend.id].sort();
    const { rows: [conversation] } = await query(
      "INSERT INTO dm_conversations (kind, first_user_id, second_user_id, invite_status) VALUES ('direct', $1, $2, 'accepted') RETURNING id", [low, high]);
    await query("INSERT INTO dm_members (conversation_id, user_id) VALUES ($1, $2), ($1, $3)", [conversation.id, spammer.id, friend.id]);
    for (const sender of [spammer, spammer, friend])
      await query(`INSERT INTO dm_messages (id, conversation_id, sender_id, sender_device_id, version, iv, ciphertext, signature, envelopes)
        VALUES (gen_random_uuid(), $1, $2, gen_random_uuid(), 1, 'iv', 'secret', 'signature', '{}')`, [conversation.id, sender.id]);
    const ban = (removeContent) => call(admin, `/api/admin/users/${spammer.id}/account`, "PATCH",
      { action: "ban", reason: "Spam", removeContent, ground: { type: "terms", ref: "5.7", facts: "Sent spam" } });
    const count = async (text) => (await query(text, [spammer.id])).rowCount;
    assert.equal((await ban(false)).status, 204);
    assert.equal(await count("SELECT 1 FROM posts WHERE author_id = $1"), 61);
    assert.equal((await ban(true)).status, 204);
    assert.equal(await count("SELECT 1 FROM posts WHERE author_id = $1"), 0);
    assert.equal(await count("SELECT 1 FROM post_reposts WHERE user_id = $1"), 0);
    const { rows: messages } = await query("SELECT sender_id = $1 AS spam, deleted_at IS NOT NULL AS deleted, ciphertext FROM dm_messages ORDER BY sequence", [spammer.id]);
    assert.deepEqual(messages, [
      { spam: true, deleted: true, ciphertext: "" }, { spam: true, deleted: true, ciphertext: "" }, { spam: false, deleted: false, ciphertext: "secret" },
    ]);
    assert.equal((await query("SELECT 1 FROM posts WHERE id = ANY($1)", [[reply, other]])).rowCount, 2);
    const { rows: [log] } = await query("SELECT detail FROM moderation_activity WHERE action = 'removeUserContent' AND target_id = $1", [spammer.id]);
    assert.equal(log.detail, "61 posts, 2 messages, 1 reposts");
  });
}));
