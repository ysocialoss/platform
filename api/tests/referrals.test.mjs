import assert from "node:assert/strict";
import test from "node:test";
import { withApi } from "./helpers/api.mjs";

test("one permanent link brings in any number of people", (t) => withApi({}, async ({ call, member, query, signUp, visitor }) => {
  const inviter = await member("inviter");
  const admin = await member("admin", { role: "admin" });
  const listed = async () => (await call(inviter, "/api/invites")).body;
  let code;

  await t.test("the link is created once, also when several devices ask at the same time", async () => {
    const answers = await Promise.all([listed(), listed(), listed()]);
    code = answers[0].link.code;
    assert.deepEqual([...new Set(answers.map(({ link }) => link.code))], [code]);
    assert.equal(answers[0].joined, 0);
    assert.deepEqual(answers[0].people, []);
    assert.equal((await call(null, "/api/invites")).status, 401);
  });

  await t.test("released Android versions see the link as one open invite", async () => {
    const { allowance, used, remaining, invites } = await listed();
    assert.deepEqual([allowance, used, remaining], [0, 0, 0]);
    assert.equal(invites.length, 1);
    assert.deepEqual(
      { id: invites[0].id, code: invites[0].code, status: invites[0].status, expiresAt: invites[0].expiresAt, redeemedBy: invites[0].redeemedBy },
      { id: inviter.id, code, status: "open", expiresAt: "", redeemedBy: null },
    );
  });

  await t.test("several people join through the same link and can post at once", async () => {
    assert.deepEqual((await call(null, `/api/invites/${code}`)).body, { valid: true, inviter: { handle: "inviter", displayName: "inviter" } });
    for (const handle of ["first", "second", "third"]) {
      const guest = await visitor(handle, code);
      assert.equal((await signUp(guest, handle)).status, 201);
      assert.equal((await call(guest, "/api/posts", "POST", { content: `Hello from ${handle}` })).status, 201);
    }
    const { joined, people } = await listed();
    assert.equal(joined, 3);
    assert.deepEqual(people.map(({ handle }) => handle).sort(), ["first", "second", "third"]);
    const { rows: [identity] } = await query("SELECT pending_invite_code FROM auth_identities WHERE username = 'first'");
    assert.equal(identity.pending_invite_code, null);
    const { rows: [first] } = await query("SELECT id FROM users WHERE handle = 'first'");
    assert.equal((await call(admin, `/api/admin/user/${first.id}`)).body.referrals.invitedBy.handle, "inviter");
    assert.equal((await call(admin, `/api/admin/user/${inviter.id}`)).body.referrals.joined, 3);
  });

  await t.test("signing up works without a code and with an unknown one", async () => {
    for (const [handle, pending] of [["nocode", null], ["bogus", "A".repeat(22)]]) {
      const guest = await visitor(handle, pending);
      assert.equal((await signUp(guest, handle)).status, 201);
      assert.equal((await call(guest, "/api/posts", "POST", { content: `Hello from ${handle}` })).status, 201);
    }
    assert.equal((await listed()).joined, 3);
  });

  await t.test("a reset replaces the link and closes invites from before", async () => {
    await query("INSERT INTO invites (code, inviter_id, expires_at) VALUES ('oldopeninvite000001', $1, now() + interval '5 days')", [inviter.id]);
    assert.equal((await call(null, "/api/invites/oldopeninvite000001")).body.valid, true);
    const reset = await call(inviter, "/api/invites/reset", "POST");
    assert.equal(reset.status, 200);
    assert.notEqual(reset.body.link.code, code);
    assert.equal((await call(null, `/api/invites/${code}`)).body.valid, false);
    assert.equal((await call(null, "/api/invites/oldopeninvite000001")).body.valid, false);
    assert.equal((await call(inviter, `/api/invites/${admin.id}`, "DELETE")).status, 404);
    assert.equal((await call(inviter, `/api/invites/${inviter.id}`, "DELETE")).status, 204);
    assert.equal((await call(null, `/api/invites/${reset.body.link.code}`)).body.valid, false);
    code = (await listed()).link.code;
    assert.equal((await call(null, `/api/invites/${code}`)).body.valid, true);
  });

  await t.test("a single-use invite from before still works once", async () => {
    await query("INSERT INTO invites (code, inviter_id, expires_at) VALUES ('oldopeninvite000002', $1, now() + interval '5 days'), ('oldopeninvite000003', $1, now() - interval '1 day')", [inviter.id]);
    const joined = (await listed()).joined;
    for (const [handle, old] of [["olduser", "oldopeninvite000002"], ["toolate", "oldopeninvite000002"], ["expired", "oldopeninvite000003"]])
      assert.equal((await signUp(await visitor(handle, old), handle)).status, 201);
    assert.equal((await listed()).joined, joined + 1);
    assert.equal((await call(null, "/api/invites/oldopeninvite000002")).body.valid, false);
  });

  await t.test("links of banned and held members are invalid but never stop a signup", async () => {
    for (const column of ["banned_at", "held_at"]) {
      await query(`UPDATE users SET ${column} = now() WHERE id = $1`, [inviter.id]);
      assert.equal((await call(null, `/api/invites/${code}`)).body.valid, false);
      const handle = `via_${column}`;
      assert.equal((await signUp(await visitor(handle, code), handle)).status, 201);
      assert.equal((await query("SELECT 1 FROM referrals r JOIN users u ON u.id = r.user_id WHERE u.handle = $1", [handle])).rowCount, 0);
      await query(`UPDATE users SET ${column} = NULL WHERE id = $1`, [inviter.id]);
    }
  });

  await t.test("people who were banned or deleted leave the list", async () => {
    const before = (await listed()).joined;
    await query("UPDATE users SET banned_at = now() WHERE handle = 'first'");
    await query("DELETE FROM users WHERE handle = 'second'");
    const { joined, people } = await listed();
    assert.equal(joined, before - 2);
    assert.ok(people.every(({ handle }) => handle !== "first" && handle !== "second"));
  });

  await t.test("ten signups in a day alert staff without a hold", async () => {
    await query("DELETE FROM referrals WHERE inviter_id = $1", [inviter.id]);
    for (let n = 0; n < 11; n += 1) assert.equal((await signUp(await visitor(`burst_${n}`, code), `burst_${n}`)).status, 201);
    const { rows } = await query("SELECT kind FROM account_alerts WHERE user_id = $1", [inviter.id]);
    assert.deepEqual(rows, [{ kind: "referral_burst" }]);
    assert.equal((await call(inviter, "/auth/me")).body.onHold, false);
  });
}));
