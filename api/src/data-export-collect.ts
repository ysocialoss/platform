import { setTimeout as pause } from "node:timers/promises";
import { type SQL, sql } from "drizzle-orm";
import { env } from "./config.ts";
import { createDatabase, db, pool } from "./db/index.ts";
import { exportReadme } from "./data-export-readme.ts";
import { readMedia } from "./storage/r2.ts";
import type { ExportArchive } from "./storage/export-archive.ts";

const batchRows = 500;
const batchPauseMs = 20;
const mediaPauseMs = 50;

// Only plain account changes. Report handling, escalations to authorities and safety incidents
// stay out, because naming them could reveal reporters or tip off suspects.
const disclosedActions = [
  "addBadge", "removeBadge", "approveUser", "banUser", "unbanUser", "changeBio", "clearBio", "changeName", "clearName",
  "changePronouns", "changeRole", "changeUsername", "clearAvatar", "clearBanner", "replaceAvatar", "replaceBanner",
  "setInviteAllowance",
];

type Single = { single: SQL };
type Document = SQL | Single | Record<string, SQL | string>;
const single = (query: SQL): Single => ({ single: query });

function documents(userId: string): Record<string, Document> {
  const id = sql`${userId}::uuid`;
  return {
    "profile.json": single(sql`
      select id, handle, display_name, bio, pronouns, colour, role, badges, approved_at, banned_at, ban_reason,
        avatar_key, banner_key, banner_crop, banner_external_url, navigation, muted_notification_kinds,
        hide_notification_content, dm_opted_out, dm_read_receipts, notification_prompt_dismissed, identity_avatar_hidden,
        paint_id, name_paints_disabled, name_paint_animations_disabled, hat_side, feed_personalize, feed_choice_at,
        presence_status, presence_seen_at, presence_away, presence_mobile_seen_at, presence_mobile_away,
        invite_allowance, terms_version, terms_accepted_at, age_confirmed_at, changelog_seen_at, last_export_at,
        created_at, updated_at,
        coalesce((select json_agg(h.handle order by h.handle) from user_handles h where h.user_id = users.id), '[]') as reserved_handles
      from users where id = ${id}`),
    "identity.json": sql`
      select issuer, subject, username, display_name, picture, profile_synced_at, last_sign_in_at, cns_status, cns_restrictions,
        cns_status_reason, cns_status_automated, cns_status_since, cns_status_expires_at, cns_status_updated_at
      from auth_identities where user_id = ${id}`,
    "sessions.json": sql`select s.expires_at from auth_sessions s join auth_identities i on i.id = s.identity_id where i.user_id = ${id}`,
    "posts.json": sql`
      select p.id, p.parent_id, p.quoted_post_id, p.is_quote, p.content, p.gif, p.voice, p.song_id, p.image_ids, p.poll,
        p.created_at, p.edited_at, p.hidden_at,
        coalesce((select json_agg(json_build_object('content', e.content, 'version_at', e.version_at) order by e.version_at)
          from post_edits e where e.post_id = p.id), '[]') as edits,
        coalesce((select json_agg(t.topic) from post_topics t where t.post_id = p.id), '[]') as topics
      from posts p where p.author_id = ${id} order by p.created_at`,
    "drafts.json": sql`select id, content, gif, poll, song_id, image_ids, created_at, updated_at from post_drafts where user_id = ${id} order by created_at`,
    "invites.json": {
      created: sql`select i.created_at, i.expires_at, i.redeemed_at, i.revoked_at, u.handle as redeemed_by_handle from invites i left join users u on u.id = i.redeemed_by where i.inviter_id = ${id} order by i.created_at`,
      invitedBy: sql`select u.handle, i.redeemed_at from invites i join users u on u.id = i.inviter_id where i.redeemed_by = ${id}`,
    },
    "voice-chats.json": {
      hosted: sql`
        select v.post_id, v.audience, v.started_at, v.ended_at,
          coalesce((select json_agg(u.handle) from voice_chat_invitees i join users u on u.id = i.user_id where i.post_id = v.post_id), '[]') as invited,
          coalesce((select json_agg(u.handle) from users u where u.id = any(v.muted_ids)), '[]') as muted,
          coalesce((select json_agg(u.handle) from users u where u.id = any(v.removed_ids)), '[]') as removed
        from voice_chats v where v.host_id = ${id} order by v.started_at`,
      invitedTo: sql`select post_id from voice_chat_invitees where user_id = ${id}`,
      mutedIn: sql`select post_id from voice_chats where ${id} = any(muted_ids)`,
      removedFrom: sql`select post_id from voice_chats where ${id} = any(removed_ids)`,
      removalVotes: sql`
        select k.post_id, u.handle as target_handle, k.created_at
        from voice_chat_kick_votes k join users u on u.id = k.target_id where k.voter_id = ${id}`,
    },
    "connections.json": sql`select provider, external_id, username, display_name, profile_url, display_on_profile, created_at from connections where user_id = ${id}`,
    "github.json": sql`select github_id, login, contribution_count, display_on_profile, checked_at from github_connections where user_id = ${id}`,
    "domains.json": sql`select domain, verified_at, display_on_profile, created_at from user_domains where user_id = ${id}`,
    "new_year.json": sql`select year, length, shape, color, trail, explosion, created_at, updated_at from new_year_rockets where user_id = ${id} order by year`,
    "events.json": {
      submissions: sql`select s.id, e.slug as event, s.status, s.data, s.feedback, s.created_at, s.updated_at from event_submissions s join events e on e.id = s.event_id where s.user_id = ${id} order by s.created_at`,
      votes: sql`select e.slug as event, v.submission_id, v.created_at from event_votes v join events e on e.id = v.event_id where v.user_id = ${id} order by v.created_at`,
    },
    "advent.json": {
      doors: sql`select year, day, opened_at from advent_doors where user_id = ${id} order by year, day`,
      rewards: sql`select year, day, enabled, doors_opened, created_at from advent_rewards where user_id = ${id} order by year, day`,
    },
    "social.json": {
      following: sql`select u.handle, f.created_at from user_follows f join users u on u.id = f.following_id where f.follower_id = ${id}`,
      followers: sql`select u.handle, f.created_at from user_follows f join users u on u.id = f.follower_id where f.following_id = ${id}`,
      blocked: sql`select u.handle, b.created_at from user_blocks b join users u on u.id = b.blocked_id where b.blocker_id = ${id}`,
      likes: sql`select post_id, created_at from post_likes where user_id = ${id}`,
      saves: sql`select post_id, created_at from post_saves where user_id = ${id}`,
      reposts: sql`select post_id, audience, created_at from post_reposts where user_id = ${id}`,
      pollVotes: sql`select post_id, option_index from poll_votes where user_id = ${id}`,
      mentionsOfYou: sql`select post_id from post_mentions where user_id = ${id}`,
      pinnedPost: sql`select post_id from profile_pins where user_id = ${id}`,
      paints: sql`select p.paint_id, n.name, p.granted_at from user_paints p join paints n on n.id = p.paint_id where p.user_id = ${id}`,
    },
    "notifications.json": sql`
      select n.kind, n.post_id, n.created_at, n.read_at, u.handle as actor_handle
      from notifications n join users u on u.id = n.actor_id where n.recipient_id = ${id} order by n.created_at`,
    "push_subscriptions.json": sql`select endpoint, muted_until, muted_forever from push_subscriptions where user_id = ${id}`,
    "feed_events.json": sql`
      select type, post_id, author_id, surface, position, request_id, session_id, seq, value, detail, client, origin, client_at, created_at
      from feed_events where user_id = ${id} order by id`,
    "reports_filed.json": sql`
      select id, target_type, target_handle, reason, details, legal_ground, status, resolution, resolved_at, created_at
      from reports where reporter_id = ${id} order by created_at`,
    "moderation_decisions.json": sql`
      select d.id, d.action, d.target_type, d.target_key, d.excerpt, d.ground_type, d.ground_ref, d.facts,
        d.automated_detection, d.automated_decision, d.reversed_at, d.created_at,
        a.text as appeal_text, a.status as appeal_status, a.staff_note as appeal_answer, a.resolved_at as appeal_resolved_at
      from moderation_decisions d left join moderation_appeals a on a.decision_id = d.id
      where d.user_id = ${id} order by d.created_at`,
    "account_changes_by_staff.json": sql`
      select action, detail, created_at from moderation_activity
      where target_id = ${id} and action = any(${sql.param(disclosedActions)}::text[]) order by created_at`,
    "flagged_uploads.json": sql`select id, filename, confidence, created_at from post_image_flags where uploader_id = ${id} order by created_at`,
    "data_exports.json": sql`select id, status, requested_at, ready_at, expires_at from data_exports where user_id = ${id} order by requested_at`,
    "dm_metadata.json": {
      note: "Direct messages are end-to-end encrypted. The server only holds ciphertext, so their content cannot be exported here. Only your devices hold the keys to read them.",
      devices: sql`select id, label, kind, root, recovery, created_at, revoked_at from dm_devices where user_id = ${id}`,
      conversations: sql`
        select c.id, c.kind, c.name, c.invite_status, c.last_message_at, me.role, me.status, me.joined_at, me.left_at, me.hidden_at, me.muted_at,
          (select coalesce(json_agg(u.handle order by u.handle), '[]'::json) from dm_members o
            join users u on u.id = o.user_id where o.conversation_id = c.id and o.user_id <> ${id}) as with_handles,
          (select count(*)::int from dm_messages m where m.conversation_id = c.id and m.sender_id = ${id} and m.kind = 'user') as messages_sent
        from dm_members me
        join dm_conversations c on c.id = me.conversation_id
        where me.user_id = ${id}
        order by c.created_at`,
      messagesSent: sql`
        select m.id, m.conversation_id, m.created_at, m.edited_at, m.deleted_at, m.ciphertext
        from dm_members me join dm_messages m on m.conversation_id = me.conversation_id
        where me.user_id = ${id} and m.sender_id = ${id} and m.kind = 'user' order by m.created_at`,
      attachmentsSent: sql`select id, conversation_id, message_id, size, created_at from dm_attachments where uploader_id = ${id} order by created_at`,
      reactions: sql`select message_id, emoji, created_at from dm_reactions where user_id = ${id} order by created_at`,
      pollVotes: sql`select message_id, option, created_at from dm_poll_votes where user_id = ${id} order by created_at`,
      readReceipts: sql`select message_id, read_at from dm_receipts where user_id = ${id} order by read_at`,
      callsStarted: sql`select id, conversation_id, started_at, ended_at from dm_calls where started_by = ${id} order by started_at`,
      callsJoined: sql`select call_id, joined_at from dm_call_participants where user_id = ${id} order by joined_at`,
    },
  };
}

type MediaRow = { name: string; key: string | null; image_id: string | null; post_id: string | null; withheld: boolean };

function mediaQueries(userId: string) {
  const id = sql`${userId}::uuid`;
  const illegal = (post: SQL) => sql`exists (
    select 1 from posts h join moderation_decisions d on d.target_key = h.id and d.target_type = 'post'
    where h.id = ${post} and h.hidden_at is not null and d.ground_type = 'illegal' and d.reversed_at is null)`;
  const stored = (query: SQL) => sql`
    select 'media/' || k.key as name, k.key, null::uuid as image_id, null::uuid as post_id, false as withheld from (${query}) k where k.key is not null`;
  return [
    sql`
      select 'media/' || case
          when i.post_id is not null then 'posts/' || i.post_id || '/'
          when i.draft_id is not null then 'drafts/' || i.draft_id || '/'
          else 'uploads/' end || i.id || '.avif' as name,
        i.object_key as key, i.id as image_id, i.post_id, ${illegal(sql`i.post_id`)} as withheld
      from post_images i where i.uploader_id = ${id}`,
    sql`
      select 'media/' || (p.voice->>'key') as name, p.voice->>'key' as key, null::uuid as image_id, p.id as post_id,
        ${illegal(sql`p.id`)} as withheld
      from posts p where p.author_id = ${id} and p.voice->>'key' is not null`,
    stored(sql`
      select avatar_key as key from users where id = ${id}
      union select banner_key from users where id = ${id}
      union select key from avatar_history where user_id = ${id}
      union select object_key from event_submission_images where uploader_id = ${id}`),
  ];
}

export class ExportOwnerMissing extends Error {}

async function* readRows(query: SQL, signal: AbortSignal) {
  const client = await pool.connect();
  let finished = false;
  try {
    const database = createDatabase(client);
    await client.query("BEGIN READ ONLY");
    await client.query("SET LOCAL timezone = 'UTC'");
    await database.execute(sql`declare export_rows no scroll cursor for select row_to_json(r)::text as row from (${query}) r`);
    for (;;) {
      signal.throwIfAborted();
      const { rows } = await client.query<{ row: string }>(`FETCH ${batchRows} FROM export_rows`);
      for (const { row } of rows) yield row;
      if (rows.length < batchRows) break;
      await pause(batchPauseMs, undefined, { signal });
    }
    await client.query("COMMIT");
    finished = true;
  } finally {
    client.release(!finished);
  }
}

async function* jsonArray(query: SQL, signal: AbortSignal) {
  let first = true;
  yield "[";
  for await (const row of readRows(query, signal)) {
    yield first ? `\n${row}` : `,\n${row}`;
    first = false;
  }
  yield first ? "]" : "\n]";
}

async function* jsonDocument(document: Document, signal: AbortSignal): AsyncGenerator<string> {
  if ("queryChunks" in document) {
    yield* jsonArray(document as SQL, signal);
    return;
  }
  if ("single" in document) {
    for await (const row of readRows((document as Single).single, signal)) {
      yield row;
      return;
    }
    throw new ExportOwnerMissing();
  }
  let first = true;
  yield "{";
  for (const [name, value] of Object.entries(document as Record<string, SQL | string>)) {
    yield `${first ? "" : ","}\n${JSON.stringify(name)}: `;
    first = false;
    if (typeof value === "string") yield JSON.stringify(value);
    else yield* jsonArray(value, signal);
  }
  yield "\n}";
}

async function readImage(row: MediaRow, signal: AbortSignal) {
  if (row.key) return readMedia(row.key, signal);
  const { rows: [image] } = await db.execute<{ data: Buffer | null; object_key: string | null }>(
    sql`select data, object_key from post_images where id = ${row.image_id}::uuid`);
  if (image?.object_key) return readMedia(image.object_key, signal);
  return image?.data ? new Uint8Array(image.data) : null;
}

export async function collectExport(
  userId: string,
  archive: Pick<ExportArchive, "addText" | "addFile">,
  { signal, tolerateUnreadable = false }: { signal: AbortSignal; tolerateUnreadable?: boolean },
) {
  await archive.addText("README.txt", [exportReadme({ appOrigin: env.APP_ORIGIN, createdAt: new Date() })]);
  for (const [name, document] of Object.entries(documents(userId)))
    await archive.addText(name, jsonDocument(document, signal));

  const index: { file: string; status: "included" | "missing" | "unreadable" | "withheld"; bytes?: number; post_id?: string }[] = [];
  for (const query of mediaQueries(userId)) {
    const media: MediaRow[] = [];
    for await (const row of readRows(query, signal)) media.push(JSON.parse(row) as MediaRow);
    for (const row of media) {
      const entry = { file: row.name, ...(row.post_id && { post_id: row.post_id }) };
      if (row.withheld) {
        index.push({ ...entry, status: "withheld" });
        continue;
      }
      let bytes: Uint8Array | null;
      try {
        bytes = await readImage(row, signal);
        if (bytes && !bytes.length) throw new Error("Empty media object");
      } catch (error) {
        if (!tolerateUnreadable || signal.aborted) throw error;
        index.push({ ...entry, status: "unreadable" });
        continue;
      }
      if (bytes) await archive.addFile(row.name, bytes);
      index.push({ ...entry, status: bytes ? "included" : "missing", ...(bytes && { bytes: bytes.length }) });
      await pause(mediaPauseMs, undefined, { signal });
    }
  }
  await archive.addText("media.json", [JSON.stringify(index, null, 2)]);
}
