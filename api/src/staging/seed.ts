import type pg from "pg";
import { termsVersion } from "../legal.ts";
import { personas, stagingIssuer } from "./personas.ts";

export const profiles = {
  minimal: { fillers: 0, posts: 0, replies: 0, likes: 0, bulkPosts: 0, compliance: false },
  standard: { fillers: 30, posts: 300, replies: 150, likes: 900, bulkPosts: 0, compliance: false },
  bulk: { fillers: 200, posts: 300, replies: 150, likes: 900, bulkPosts: 10_000, compliance: false },
  compliance: { fillers: 30, posts: 300, replies: 150, likes: 900, bulkPosts: 0, compliance: true },
} as const;

export type ProfileName = keyof typeof profiles;

const phrases = [
  "Just shipped a small fix and it feels great",
  "Coffee first, code later",
  "Anyone else testing the new feed today?",
  "Long walk, short thoughts",
  "This build finally passes on the first try",
  "Trying out polls again, vote below",
  "Reading about local first apps tonight",
  "Weekend plan: absolutely nothing",
  "Hot take: dark mode is a personality",
  "Found an old notebook full of ideas",
  "The staging server says hello",
  "Today I learned something about Postgres locks",
];
const topics = ["gaming", "music", "coding", "photos", "news", "sports", "books", "food"];

export async function resetSchema(client: pg.PoolClient) {
  await client.query("DROP SCHEMA IF EXISTS drizzle CASCADE");
  await client.query("DROP SCHEMA IF EXISTS public CASCADE");
  await client.query("CREATE SCHEMA public");
}

export async function seededWith(client: pg.PoolClient, nonce: string) {
  const { rows } = await client.query("SELECT to_regclass('staging.seed_runs') IS NOT NULL AS present");
  if (!rows[0].present) return false;
  const { rowCount } = await client.query("SELECT 1 FROM staging.seed_runs WHERE nonce = $1", [nonce]);
  return rowCount === 1;
}

export async function markSeeded(client: pg.PoolClient, nonce: string, name: ProfileName) {
  await client.query("CREATE SCHEMA IF NOT EXISTS staging");
  await client.query("CREATE TABLE IF NOT EXISTS staging.seed_runs (nonce text PRIMARY KEY, profile text NOT NULL, seeded_at timestamptz NOT NULL DEFAULT now())");
  await client.query("INSERT INTO staging.seed_runs (nonce, profile) VALUES ($1, $2) ON CONFLICT (nonce) DO NOTHING", [nonce, name]);
}

export async function seed(client: pg.PoolClient, name: ProfileName, now = new Date()) {
  const profile = profiles[name];
  const at = now.toISOString();
  await client.query("BEGIN");
  try {
    await client.query("SELECT setseed(0.4242)");
    for (const persona of personas) {
      let userId: string | null = null;
      if (persona.state !== "onboarding") {
        const { rows: [user] } = await client.query(
          `INSERT INTO users (handle, display_name, role, held_at, hold_reason, banned_at, ban_reason, feed_choice_at,
             terms_version, terms_accepted_at, age_confirmed_at, created_at, new_until)
           VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $8, $8, $8, NULL) RETURNING id`,
          [
            persona.name,
            persona.displayName,
            persona.role,
            persona.state === "held" ? at : null,
            persona.state === "held" ? "Staging persona" : null,
            persona.state === "banned" ? at : null,
            persona.state === "banned" ? "Staging persona" : null,
            at,
            termsVersion,
          ],
        );
        userId = user.id;
      }
      await client.query(
        `INSERT INTO auth_identities (issuer, subject, user_id, username, display_name) VALUES ($1, $2, $3, $2, $4)`,
        [stagingIssuer, persona.name, userId, persona.displayName],
      );
    }
    await client.query(
      `INSERT INTO users (handle, display_name, new_until, feed_choice_at, terms_version, terms_accepted_at, age_confirmed_at, created_at)
       SELECT 'tester' || lpad(n::text, 3, '0'), 'Tester ' || n, NULL, $1, $2, $1, $1, $1::timestamptz - (n || ' hours')::interval
       FROM generate_series(1, $3::int) AS n`,
      [at, termsVersion, profile.fillers],
    );
    await client.query(
      `INSERT INTO user_blocks (blocker_id, blocked_id)
       SELECT (SELECT id FROM users WHERE handle = 'blocker'), (SELECT id FROM users WHERE handle = 'blocked')`,
    );
    if (profile.fillers > 0) await seedActivity(client, profile, at);
    if (profile.compliance) await seedCompliance(client, at);
    await client.query("COMMIT");
  } catch (error) {
    await client.query("ROLLBACK");
    throw error;
  }
}

async function seedActivity(client: pg.PoolClient, profile: (typeof profiles)[ProfileName], at: string) {
  const authors = `(SELECT array_agg(id ORDER BY handle) AS ids FROM users
    WHERE held_at IS NULL AND banned_at IS NULL AND handle NOT IN ('newbie', 'moderator', 'admin'))`;
  const pick = (array: string) => `(${array})[1 + floor(random() * array_length(${array}, 1))::int]`;
  await client.query(
    `INSERT INTO posts (author_id, content, created_at)
     SELECT ${pick("a.ids")}, ${pick("$1::text[]")} || ' #' || ${pick("$2::text[]")},
            $3::timestamptz - random() * interval '14 days'
     FROM generate_series(1, $4::int), ${authors} AS a`,
    [phrases, topics, at, profile.posts + profile.bulkPosts],
  );
  await client.query(
    `INSERT INTO posts (author_id, content, created_at)
     SELECT (SELECT id FROM users WHERE handle = 'creator'), ${pick("$1::text[]")} || ' #' || ${pick("$2::text[]")},
            $3::timestamptz - (n || ' hours')::interval
     FROM generate_series(1, 40) AS n`,
    [phrases, topics, at],
  );
  await client.query(
    `INSERT INTO posts (author_id, content, poll, created_at)
     SELECT (SELECT id FROM users WHERE handle = 'creator'), '',
            jsonb_build_object('title', 'Staging poll ' || n, 'options', jsonb_build_array('Yes', 'No', 'Maybe'), 'anonymous', n = 2),
            $1::timestamptz - (n || ' minutes')::interval
     FROM generate_series(1, 3) AS n`,
    [at],
  );
  await client.query(
    `INSERT INTO post_topics (post_id, topic)
     SELECT id, substring(content FROM '#([a-z0-9_]+)$') FROM posts WHERE content ~ '#[a-z0-9_]+$'`,
  );
  await client.query(
    `WITH roots AS (SELECT array_agg(id ORDER BY created_at, id) AS ids FROM posts WHERE parent_id IS NULL)
     INSERT INTO posts (author_id, parent_id, content, created_at)
     SELECT ${pick("a.ids")}, ${pick("r.ids")}, ${pick("$1::text[]")}, $2::timestamptz - random() * interval '2 days'
     FROM generate_series(1, $3::int), ${authors} AS a, roots AS r`,
    [phrases, at, profile.replies],
  );
  await client.query(
    `WITH everyone AS (SELECT array_agg(id ORDER BY handle) AS ids FROM users WHERE held_at IS NULL AND banned_at IS NULL),
          roots AS (SELECT array_agg(id ORDER BY created_at, id) AS ids FROM posts)
     INSERT INTO post_likes (post_id, user_id)
     SELECT ${pick("r.ids")}, ${pick("e.ids")} FROM generate_series(1, $1::int), everyone AS e, roots AS r
     ON CONFLICT DO NOTHING`,
    [profile.likes],
  );
  await client.query(
    `INSERT INTO user_follows (follower_id, following_id)
     SELECT f.id, p.id FROM users f, users p
     WHERE f.handle LIKE 'tester%' AND p.handle IN ('popular', 'creator')
     ON CONFLICT DO NOTHING`,
  );
  await client.query(
    `INSERT INTO user_follows (follower_id, following_id)
     SELECT a.id, b.id FROM users a, users b
     WHERE a.handle LIKE 'tester%' AND b.handle LIKE 'tester%' AND a.id <> b.id AND random() < $1
     ON CONFLICT DO NOTHING`,
    [profile.bulkPosts > 0 ? 0.3 : 0.1],
  );
  await client.query(
    `INSERT INTO user_follows (follower_id, following_id)
     SELECT p.id, t.id FROM users p, users t
     WHERE p.handle IN ('creator', 'popular', 'blocker', 'blocked') AND t.handle LIKE 'tester%' AND random() < 0.5
     ON CONFLICT DO NOTHING`,
  );
  await client.query(
    `INSERT INTO notifications (recipient_id, actor_id, kind, subject, created_at)
     SELECT f.following_id, f.follower_id, 'follow', f.following_id::text, f.created_at
     FROM user_follows f JOIN users u ON u.id = f.following_id WHERE u.handle IN ('popular', 'creator')
     ON CONFLICT DO NOTHING`,
  );
  await client.query(
    `INSERT INTO notifications (recipient_id, actor_id, kind, post_id, subject, created_at)
     SELECT p.author_id, l.user_id, 'like', p.id, p.id::text, l.created_at
     FROM post_likes l JOIN posts p ON p.id = l.post_id JOIN users u ON u.id = p.author_id
     WHERE u.handle IN ('popular', 'creator') AND l.user_id <> p.author_id
     ON CONFLICT DO NOTHING`,
  );
  await client.query(
    `INSERT INTO notifications (recipient_id, actor_id, kind, post_id, subject, created_at)
     SELECT parent.author_id, reply.author_id, 'reply', reply.id, reply.id::text, reply.created_at
     FROM posts reply JOIN posts parent ON parent.id = reply.parent_id JOIN users u ON u.id = parent.author_id
     WHERE u.handle IN ('popular', 'creator') AND reply.author_id <> parent.author_id
     ON CONFLICT DO NOTHING`,
  );
  await client.query(
    `WITH targets AS (
       SELECT p.id, p.content, p.created_at, a.id AS author_id, a.handle, a.display_name,
              row_number() OVER (ORDER BY p.created_at DESC, p.id) AS n
       FROM posts p JOIN users a ON a.id = p.author_id WHERE a.handle LIKE 'tester%' AND p.parent_id IS NULL
     ), reporters AS (
       SELECT id, handle, row_number() OVER (ORDER BY handle DESC) AS n FROM users WHERE handle LIKE 'tester%'
     )
     INSERT INTO reports (reporter_id, reporter_handle, target_type, target_key, target_user_id, target_handle, reason, details, snapshot, created_at)
     SELECT r.id, r.handle, 'post', t.id, t.author_id, t.handle, (ARRAY['spam', 'harassment', 'misinformation'])[t.n],
            'Seeded staging report', jsonb_build_object(
              'type', 'post', 'kind', 'Post', 'authorHandle', t.handle, 'authorName', t.display_name, 'content', t.content,
              'parentId', null, 'quotedPostId', null, 'gifUrl', null, 'imageIds', '[]'::jsonb, 'hasVoice', false,
              'pollTitle', null, 'createdAt', to_char(t.created_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.MS"Z"')),
            $1::timestamptz - (t.n || ' hours')::interval
     FROM targets t JOIN reporters r ON r.n = t.n WHERE t.n <= 3 AND r.id <> t.author_id`,
    [at],
  );
}

async function seedCompliance(client: pg.PoolClient, at: string) {
  await client.query(`UPDATE users SET last_export_at = $1 WHERE handle = 'tester001'`, [at]);
  await client.query(
    `UPDATE auth_identities SET cns_status = 'restricted', cns_restrictions = '{posting}', cns_status_reason = 'Staging restriction',
       cns_status_since = $1, cns_status_updated_at = $1
     WHERE user_id = (SELECT id FROM users WHERE handle = 'tester002')`,
    [at],
  );
  await client.query(
    `INSERT INTO deleted_accounts (user_id, deleted_at) VALUES (gen_random_uuid(), $1::timestamptz - interval '3 days')`,
    [at],
  );
}
