import { randomUUID } from "node:crypto";
import { once } from "node:events";
import { fileURLToPath } from "node:url";
import { config } from "dotenv";
import { migrate } from "drizzle-orm/node-postgres/migrator";
import pg from "pg";

config({ path: new URL("../../.env", import.meta.url), quiet: true });

export const migrationsFolder = fileURLToPath(new URL("../../drizzle", import.meta.url));

export async function withDatabase(run) {
  const connection = new pg.Pool({ connectionString: process.env.DATABASE_URL });
  const name = `ysocial_test_${randomUUID().replaceAll("-", "")}`;
  const url = new URL(process.env.DATABASE_URL);
  url.pathname = `/${name}`;
  try {
    await connection.query(`CREATE DATABASE ${name}`);
    await run(url.href);
  } finally {
    await connection.query(`DROP DATABASE IF EXISTS ${name} WITH (FORCE)`);
    await connection.end();
  }
}

export const withApi = (options, run) => withDatabase(async (databaseUrl) => {
  Object.assign(process.env, {
    DATABASE_URL: databaseUrl, NODE_ENV: "test", APP_ORIGIN: "http://localhost:3000", ADMIN_ORIGIN: "http://localhost:3200",
    SESSION_ENCRYPTION_KEY: "a".repeat(64), RATE_LIMIT_IP_PER_MINUTE: "100000", ...options,
  });
  const database = await import("../../src/db/index.ts");
  const { app } = await import("../../src/app.ts");
  const { hash } = await import("../../src/auth/secrets.ts");
  await migrate(database.db, { migrationsFolder });
  const server = app.listen(0, "127.0.0.1");
  await once(server, "listening");
  const base = `http://127.0.0.1:${server.address().port}`;
  const query = (text, values) => database.pool.query(text, values);

  async function session(identityId) {
    const token = randomUUID();
    await query(
      "INSERT INTO auth_sessions (token_hash, identity_id, encrypted_tokens, refresh_after, expires_at, session_version) SELECT $1, id, 'unused', now() + interval '1 day', now() + interval '2 days', session_version FROM auth_identities WHERE id = $2",
      [hash(token), identityId],
    );
    return token;
  }
  async function visitor(subject, code = null) {
    const { rows: [identity] } = await query(
      "INSERT INTO auth_identities (issuer, subject, username, pending_invite_code) VALUES ('https://test.invalid', $1, $1, $2) RETURNING id",
      [subject, code],
    );
    return { identityId: identity.id, token: await session(identity.id) };
  }
  async function member(handle, { role = "user", isNew = false } = {}) {
    const { rows: [user] } = await query(
      "INSERT INTO users (handle, display_name, role, new_until) VALUES ($1, $1, $2, CASE WHEN $3 THEN now() + interval '72 hours' END) RETURNING id",
      [handle, role, isNew],
    );
    const { identityId, token } = await visitor(handle);
    await query("UPDATE auth_identities SET user_id = $1 WHERE id = $2", [user.id, identityId]);
    return { id: user.id, handle, role, identityId, token, newUntil: isNew ? new Date(Date.now() + 72 * 3600_000) : null };
  }
  async function call(who, path, method = "GET", body, origin) {
    const response = await fetch(base + path, {
      method,
      headers: {
        ...(who ? { Cookie: `session=${who.token}` } : {}),
        Origin: origin ?? (path.startsWith("/api/admin") ? "http://localhost:3200" : "http://localhost:3000"),
        "Content-Type": "application/json",
      },
      body: body === undefined ? undefined : JSON.stringify(body),
    });
    const text = await response.text();
    return { status: response.status, headers: response.headers, body: text.startsWith("{") ? JSON.parse(text) : text };
  }
  const signUp = (who, handle) => call(who, "/auth/profile", "POST", { handle, acceptTerms: true, ageConfirmed: true });
  try {
    await run({ call, member, query, session, signUp, visitor, pool: database.pool });
  } finally {
    server.closeAllConnections();
    await new Promise((resolve) => server.close(resolve));
    await database.pool.end();
  }
});
