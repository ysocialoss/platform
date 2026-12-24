import { z } from "zod/mini";
import { beginConnectionRetry } from "./connection-status";
import {
  AccountApi,
  ApiError,
  BlocksApi,
  ContactApi,
  InvitesApi,
  LegalApi,
  LinkedAccountsApi,
  MediaUrl,
  ModerationApi,
  NotificationSettingsApi,
  NotificationsApi,
  PostsApi,
  ProfilesApi,
  ReportsApi,
  SuggestionsApi,
  VoiceChatsApi,
  VoicesApi,
  setFeedContextProvider,
} from "@ysocialoss/shared";
import { feedContext } from "@/features/feed/tracking/tracker";
import type { User } from "./shared-types";

setFeedContextProvider(feedContext);

export const bannerCropSchema = z.object({
  x: z.number(),
  y: z.number(),
  width: z.number(),
  height: z.number(),
});
export type BannerCrop = z.infer<typeof bannerCropSchema>;
const paintStopSchema = z.object({
  color: z.string().check(z.regex(/^#[0-9a-fA-F]{6}$/)),
  at: z.number().check(z.gte(0)).check(z.lte(1)),
});
export const paintDefinitionSchema = z.discriminatedUnion("kind", [
  z.object({
    kind: z.literal("linear"),
    angle: z.number().check(z.gte(0)).check(z.lte(360)),
    interpolation: z.optional(z.literal("step")),
    stops: z.array(paintStopSchema).check(z.minLength(2)).check(z.maxLength(8)),
  }),
  z.object({
    kind: z.literal("radial"),
    shape: z.enum(["circle", "ellipse"]),
    stops: z.array(paintStopSchema).check(z.minLength(2)).check(z.maxLength(8)),
  }),
]);
export const paintSchema = z.object({
  id: z.string(),
  name: z.string(),
  definition: paintDefinitionSchema,
});
export type PaintDefinition = z.infer<typeof paintDefinitionSchema>;
export type Paint = z.infer<typeof paintSchema>;
// A paint that fails to parse falls back to the plain name instead of breaking the list.
const userPaintSchema = z.catch(z.nullable(paintSchema), null);
const eveStarSchema = z._default(z.catch(z.nullable(z.object({ year: z.number(), doors: z.number() })), null), null);
export const userSchema = z.object({
  id: z.string(),
  handle: z.string(),
  displayName: z.string(),
  avatarUrl: z.nullable(z.string()),
  paint: userPaintSchema,
  eveStar: eveStarSchema,
});
export const repostAudienceSchema = z.enum(["public", "friends"]);
export type RepostAudience = z.infer<typeof repostAudienceSchema>;
const postImageIdsSchema = z._default(z.array(z.uuid()), []);
const postImageMetaSchema = z.object({
  id: z.uuid(),
  width: z.nullable(z.int().check(z.positive())),
  height: z.nullable(z.int().check(z.positive())),
  blurhash: z.nullable(z.string()),
});
export type PostImageMeta = z.infer<typeof postImageMetaSchema>;
const uploadedImageSchema = z.object({
  id: z.uuid(),
  width: z._default(z.nullable(z.int().check(z.positive())), null),
  height: z._default(z.nullable(z.int().check(z.positive())), null),
  blurhash: z._default(z.nullable(z.string()), null),
});
const postImagesSchema = z._default(z.array(postImageMetaSchema), []);
const songSchema = z.object({
  id: z.int().check(z.positive()),
  title: z.string(),
  artist: z.string(),
  album: z._default(z.nullable(z.string()), null),
  coverMd5: z.nullable(z.string()),
  duration: z._default(z.number(), 0),
  explicit: z._default(z.boolean(), false),
  hasPreview: z.boolean(),
  deezerUrl: z.string(),
  links: z._default(z.record(z.string(), z.string()), {}),
  linksResolved: z._default(z.boolean(), false),
  linksPending: z._default(z.boolean(), false),
});
export type Song = z.infer<typeof songSchema>;
export type SongSearchItem = Pick<
  Song,
  "id" | "title" | "artist" | "album" | "coverMd5" | "duration" | "explicit" | "hasPreview"
>;
/** The post embedded in a quote, one level deep. */
const quotedPostSchema = z.object({
  id: z.string(),
  content: z.string(),
  imageIds: postImageIdsSchema,
  images: postImagesSchema,
  gif: z._default(z.nullable(z
    .object({ url: z.string(), title: z.string() })), null),
  song: z._default(z.nullable(songSchema), null),
  createdAt: z.string(),
  editedAt: z.nullable(z.string()),
  parentId: z.nullable(z.string()),
  pollTitle: z.nullable(z.string()),
  isQuote: z.boolean(),
  mentions: z._default(z
    .array(
      z.object({ id: z.string(), handle: z.string(), username: z.string() }),
    ), []),
  author: userSchema,
});
const quoteSchema = z.discriminatedUnion("state", [
  z.object({ state: z.literal("available"), post: quotedPostSchema }),
  z.object({ state: z.literal("unavailable") }),
]);
export type QuotedPost = z.infer<typeof quotedPostSchema>;
export type PostQuote = z.infer<typeof quoteSchema>;
/** Why a post sits in a list as a repost: who shared it and how widely. */
const repostContextSchema = z.object({
  by: userSchema,
  audience: repostAudienceSchema,
  others: z.int().check(z.nonnegative()),
});
export type RepostContext = z.infer<typeof repostContextSchema>;
const repostedBySchema = z._default(z.record(z.string(), repostContextSchema), {});
const postGifSchema = z.object({ url: z.string(), title: z.string() });
// A recorded voice message, or an uploaded audio file (kind "audio", served as Ogg/Opus).
const voiceSchema = z.object({
  url: z.string(), durationMs: z.int().check(z.gte(1000)).check(z.lte(600000)), bytes: z.int().check(z.positive()),
  waveform: z.nullish(z.array(z.int().check(z.gte(0)).check(z.lte(100))).check(z.length(48))),
  kind: z.nullish(z.enum(["voice", "audio"])),
  name: z.nullish(z.string()),
  bitrate: z.nullish(z.int()),
});
export type VoiceDraft = z.infer<typeof voiceSchema> & { token: string };
export const pollDraftSchema = z.object({
  title: z.string().check(z.trim()).check(z.minLength(1)).check(z.maxLength(120)),
  options: z
    .array(z.string().check(z.trim()).check(z.minLength(1)).check(z.maxLength(80))).check(z.minLength(2)).check(z.maxLength(6)).check(z.refine((options) =>
        new Set(options.map((option) => option.toLowerCase())).size ===
        options.length)),
  anonymous: z.boolean(),
});
const pollSchema = z.extend(pollDraftSchema, {
  options: z.array(
    z.object({ label: z.string(), votes: z.int().check(z.nonnegative()) }),
  ),
  selectedOption: z.nullable(z.int().check(z.nonnegative())),
});
export type PollDraft = z.infer<typeof pollDraftSchema>;
export type Poll = z.infer<typeof pollSchema>;
export const voiceChatAudienceSchema = z.enum(["people", "friends", "public"]);
export type VoiceChatAudience = z.infer<typeof voiceChatAudienceSchema>;
const postVoiceChatSchema = z.object({
  audience: voiceChatAudienceSchema,
  hostId: z.string(),
  participantCount: z.number(),
  startedAt: z.string(),
  endedAt: z.nullable(z.string()),
});
export type PostVoiceChat = z.infer<typeof postVoiceChatSchema>;
export type VoiceChatState = {
  postId: string;
  hostId: string;
  audience: VoiceChatAudience;
  startedAt: string;
  endedAt: string | null;
  participantCount: number;
  participants: User[];
};
const dmCallTicketSchema = z.object({ url: z.string(), token: z.string(), expiresAt: z.string(), callId: z.string() });
const dmCallSchema = z.object({
  id: z.string(),
  conversationId: z.string(),
  startedBy: z.string(),
  startedAt: z.string(),
  participants: z.array(userSchema),
  ringing: z.array(z.object({ user: userSchema, ringMs: z.number() })),
  myRingMs: z.nullable(z.number()),
});
export type DmCall = z.infer<typeof dmCallSchema>;
export const presenceStatusSchema = z.enum(["online", "idle", "dnd", "offline"]);
export type PresenceStatus = z.infer<typeof presenceStatusSchema>;
export type ShownStatus = PresenceStatus | "mobile";
export type VoiceChatInput = { audience: VoiceChatAudience; inviteeIds: string[] };
const basePostSchema = z.object({
  mentions: z._default(z
    .array(
      z.object({ id: z.string(), handle: z.string(), username: z.string() }),
    ), []),
  id: z.string(),
  parentId: z.nullable(z.string()),
  content: z.string(),
  gif: z._default(z.nullable(postGifSchema), null),
  song: z._default(z.nullable(songSchema), null),
  imageIds: postImageIdsSchema,
  images: postImagesSchema,
  voice: z._default(z.nullable(voiceSchema), null),
  poll: z._default(z.nullable(pollSchema), null),
  voiceChat: z._default(z.nullable(postVoiceChatSchema), null),
  createdAt: z.string(),
  editedAt: z.nullable(z.string()),
  editExpiresAt: z.string(),
  author: userSchema,
  likes: z.number(),
  liked: z.boolean(),
  saved: z._default(z.boolean(), false),
  pinned: z._default(z.boolean(), false),
  replies: z.number(),
  reposts: z.number(),
  reposted: z.boolean(),
  // How the viewer reposted it, if they did.
  repostAudience: z._default(z.nullable(repostAudienceSchema), null),
  quotes: z._default(z.number(), 0),
  // The embedded post when this post is a quote.
  quote: z._default(z.nullable(quoteSchema), null),
  // Who this post answers, for replies shown outside their thread.
  replyTo: z._default(z.nullable(z
    .object({
      id: z.string(),
      handle: z.string(),
      displayName: z.string(),
      paint: userPaintSchema,
      eveStar: eveStarSchema,
    })), null),
  // Mutual follows who liked this post: how many, and the first few.
  friendLikes: z._default(z.number(), 0),
  friendLikers: z._default(z.array(userSchema), []),
  // Normalized topics (#name) in the post or reply.
  topics: z._default(z.array(z.string()), []),
});
const postSchema = z.extend(basePostSchema, {
  // Topic pages only: the posts above a reply, root first.
  ancestors: z.optional(z.array(basePostSchema)),
  // Home and topic lists: the author's own first reply to this post.
  selfReply: z.optional(z.nullable(basePostSchema)),
});
const topicCountSchema = z.object({ name: z.string(), count: z.number() });
const searchUserSchema = z.extend(userSchema, {
  bio: z.string(),
  followerCount: z.number(),
});
const pageSchema = z.object({
  posts: z.array(postSchema),
  repostedBy: repostedBySchema,
  nextCursor: z.nullable(z.string()),
  serverNow: z.string(),
});
const feedPreferencesSchema = z.object({ personalize: z.boolean(), chosen: z._default(z.boolean(), true), cleared: z.optional(z.number()) });
/** A page (`website`), or a link straight to an image, which then has an `imageKey`. */
export type WebsitePreview = WebsiteLink & { description?: string | null } & (
    | { kind: "website"; siteName: string; imageKey?: string | null }
    | { kind: "image"; imageKey: string }
  );
type WebsitePreviews = { links: WebsiteLink[]; previews: WebsitePreview[]; nextOffset: number | null };
export type WebsiteLink = { href: string; title: string; iconKey?: string | null };
export type ConnectionProviderName = "discord" | "twitch" | "steam" | "spotify" | "apple_music";
type ProfileConnection = {
  provider: ConnectionProviderName;
  username: string;
  displayName: string;
  profileUrl: string;
};
export type LinkedAccount = ProfileConnection & { displayOnProfile: boolean };
type ProviderState = { provider: ConnectionProviderName; configured: boolean; connection: LinkedAccount | null };
type GithubAccount = { login: string; contributionCount: number | null };
type GithubSettings = { configured: boolean; github: (GithubAccount & { displayOnProfile: boolean }) | null };
export type ProfileBadge = {
  id: string;
  key: "moderator" | "developer" | "og" | "bug-hunter" | "community-contributor" | "event-winner" | "custom";
  label: string;
  icon: string | null;
  tooltip: string;
  rare: boolean;
};
export type ProfileTab = "posts" | "replies" | "reposts";
type RepostedBy = Record<string, RepostContext>;
type ProfileReply = { post: Post; thread: Post[] };
export type ProfileTimelinePage = {
  posts: Post[];
  replies: ProfileReply[];
  reposts: Post[];
  repostedBy: RepostedBy;
  nextCursor: string | null;
};
export type OwnedDomain = {
  id: string;
  domain: string;
  verified: boolean;
  displayOnProfile: boolean;
  record: { type: string; host: string; name: string; value: string } | null;
};
export type Translation = { text: string; source: string | null; target: string; translated: boolean };
type InvitePerson = { handle: string; displayName: string };
export type Invite = {
  id: string;
  code: string;
  createdAt: string;
  expiresAt: string;
  redeemedAt: string | null;
  status: "open" | "redeemed" | "expired" | "revoked";
  redeemedBy: InvitePerson | null;
};
export type InviteList = { allowance: number; used: number; remaining: number; invites: Invite[] };
type InviteCheck = { valid: boolean; inviter: InvitePerson | null };
/** The fields `AccountApi.updateProfile` changes and returns. */
export type ProfileDetails = { handle: string; displayName: string; bio: string; pronouns: string };
type PronounRecommendations = { languages: Record<string, string[]>; general: string[]; maxLength: number };
type ProfileInfo = User & {
  github: GithubAccount | null;
  connections: ProfileConnection[];
  domains: string[];
  badges: ProfileBadge[];
  /** Advent rewards they show. */
  cosmetics: { year: number; day: number }[];
  bio: string;
  pronouns: string;
  bannerUrl: string | null;
  bannerCrop: BannerCrop | null;
  createdAt: string;
  banReason: string | null;
  bannedAt: string | null;
  bannedBy: string | null;
  bannedByProfileHandle: string | null;
  followerCount: number;
  followingCount: number;
  postCount: number;
};
export type ProfileCard = {
  profile: ProfileInfo;
  isFollowing: boolean;
  isFollowedBy: boolean;
  isSelf: boolean;
  signedIn: boolean;
};
export type Post = z.infer<typeof postSchema>;
type PostPage = { posts: Post[]; repostedBy: RepostedBy; nextCursor: string | null; serverNow: string };
type Thread = { post: Post; ancestors: Post[]; replies: Post[]; truncated: boolean; serverNow: string };
const postDraftSchema = z.object({
  id: z.uuid(),
  content: z.string(),
  gif: z.nullable(
    z.object({
      url: z.string(),
      previewUrl: z.string(),
      title: z.string(),
      width: z.optional(z.number()),
      height: z.optional(z.number()),
      token: z.string(),
    }),
  ),
  poll: z.nullable(
    z.object({
      title: z.string(),
      options: z.array(z.string()),
      anonymous: z.boolean(),
    }),
  ),
  song: z._default(z.nullable(songSchema), null),
  imageIds: z.array(z.uuid()),
  createdAt: z.string(),
  updatedAt: z.string(),
  expiresAt: z.string(),
});
export type PostDraft = z.infer<typeof postDraftSchema>;
export type PostDraftInput = {
  content: string;
  gif: Omit<NonNullable<PostDraft["gif"]>, "token"> | null;
  poll: NonNullable<PostDraft["poll"]> | null;
  songId: number | null;
  imageIds: string[];
};
export type GifSearchItem = Awaited<
  ReturnType<typeof api.searchGifs>
>["items"][number];
export type TopicCount = z.infer<typeof topicCountSchema>;
export type SearchUser = z.infer<typeof searchUserSchema>;
export type Profile = {
  profile: ProfileInfo;
  isFollowing: boolean;
  isFollowedBy: boolean;
  blocking: boolean;
  blockedBy: boolean;
  posts: Post[];
  pinnedPost: Post | null;
  // Plain reposts and the person's own quote posts, newest first.
  reposts: Post[];
  repostedBy: RepostedBy;
  replies: ProfileReply[];
  nextCursors: Record<ProfileTab, string | null>;
  serverNow: string;
};
type SocialNotificationKind =
  | "like" | "repost" | "friends_repost" | "reply" | "follow" | "friend" | "mention" | "quote" | "voice_chat_invite";
export type NotificationPreferenceKind = SocialNotificationKind | "dm_message" | "dm_invite";
type NotificationPreferences = { mutedKinds: NotificationPreferenceKind[] };
type PushConfig = { publicKey: string | null; subscribed: boolean; promptDismissed: boolean; hideContent: boolean };

export type SocialNotification = {
  id: string;
  kind: SocialNotificationKind;
  actor: User;
  postId: string | null;
  conversationId?: string | null;
  preview: string | null;
  chatPreview?: boolean;
  onReply?: boolean;
  imageIds: string[];
  createdAt: string;
  readAt: string | null;
};
type NotificationPage = {
  notifications: SocialNotification[];
  hideContent: boolean;
  unreadCount: number;
  nextCursor: string | null;
};
export type ConnectionUser = User & { bio: string | null; isSelf: boolean; isFollowing: boolean };
type ActivityUser = User & {
  optionLabel: string | null;
  // Quote activity: the quote post this person wrote.
  quoteId: string | null;
};
export const reportReasons = [
  "spam", "harassment", "hate", "violence", "sexual", "self_harm", "misinformation", "impersonation", "ai_generated", "illegal", "other",
] as const;
export type ReportReason = (typeof reportReasons)[number];
export type ReportTarget =
  | { type: "post"; id: string }
  | { type: "user"; id: string }
  | { type: "message"; conversationId: string; messageId: string; messages: { id: string; text: string }[] };
export const legalCategories = [
  "child_sexual_abuse", "terrorism", "threats", "incitement", "insult_defamation", "unconstitutional_symbols",
  "privacy_violation", "intellectual_property", "fraud", "youth_protection", "other",
] as const;
export type LegalCategory = (typeof legalCategories)[number];
export const illegalDetailsMin = 30;
export type ReportInput = {
  reason: ReportReason;
  details: string;
  target: ReportTarget;
  legalGround?: LegalCategory;
  goodFaith?: true;
};
export type PublicReportInput = {
  url: string;
  reason: ReportReason;
  legalGround?: LegalCategory;
  details: string;
  name?: string;
  email?: string;
  goodFaith: true;
};
export type Operator = {
  name: string;
  address: string[];
  email: string;
  hashMatching: boolean;
  contacts: { privacy: string | null; abuse: string | null };
};
type PublicReportReceipt = { reference: string; receivedAt: string; statusToken: string };
type ReportTargetType = "post" | "user" | "message";
type ReportOutcome = "open" | "resolved" | "dismissed";
export type ModerationDecision = {
  id: string;
  action: string;
  targetType: ReportTargetType;
  targetKey: string | null;
  excerpt: string;
  groundType: "illegal" | "terms";
  groundRef: string;
  facts: string;
  automatedDetection: boolean;
  automatedDecision: boolean;
  fromReport: boolean;
  seenAt: string | null;
  reversedAt: string | null;
  createdAt: string;
  appeal: {
    id: string;
    text: string;
    status: "open" | "upheld" | "reversed";
    staffNote: string | null;
    resolvedAt: string | null;
    createdAt: string;
  } | null;
  appealDeadline: string;
  canAppeal: boolean;
};
export type ReportUpdate = {
  id: string;
  targetType: ReportTargetType;
  targetHandle: string;
  reason: string;
  status: ReportOutcome;
  actionTaken: boolean;
  resolvedAt: string | null;
  seenAt: string | null;
  createdAt: string;
};
export type ModerationNotices = { decisions: ModerationDecision[]; reportUpdates: ReportUpdate[]; unseen: number };
export type ReportStatus = {
  reference: string;
  targetType: ReportTargetType;
  reason: string;
  status: ReportOutcome;
  actionTaken: boolean;
  resolvedAt: string | null;
  receivedAt: string;
};
export const songCoverUrl = (coverMd5: string | null, size: 56 | 120 | 250 | 500 = 120) =>
  coverMd5 ? `/api/songs/covers/${coverMd5}?size=${size}` : null;
export const songPreviewUrl = (id: number) => `/api/songs/${id}/preview`;
export function gifMediaUrl<T extends string | null | undefined>(url: T): T {
  if (!url) return url;
  try {
    const parsed = new URL(url, window.location.origin);
    if (parsed.origin === window.location.origin) return url;
    if (!/^static\d*\.klipy\.com$/.test(parsed.hostname)) return url;
    return `/api/gifs/media?u=${encodeURIComponent(parsed.href)}` as T;
  } catch {
    return url;
  }
}
export async function downloadDataExport() {
  const { fileName, bytes }: { fileName: string; bytes: Uint8Array<ArrayBuffer> } = await AccountApi.exportData();
  const url = URL.createObjectURL(new Blob([bytes], { type: "application/zip" }));
  const link = document.createElement("a");
  link.href = url;
  link.download = fileName;
  link.click();
  setTimeout(() => URL.revokeObjectURL(url), 10_000);
}
export function waitForRetry(delay: number, signal?: AbortSignal) {
  signal?.throwIfAborted();
  return new Promise<void>((resolve, reject) => {
    function cleanup() {
      clearTimeout(timer);
      signal?.removeEventListener("abort", abort);
      window.removeEventListener("online", resume);
    }
    function resume() {
      cleanup();
      resolve();
    }
    function abort() {
      cleanup();
      reject(signal?.reason);
    }
    const timer = setTimeout(resume, delay);
    signal?.addEventListener("abort", abort, { once: true });
    window.addEventListener("online", resume, { once: true });
  });
}

// Only transport and temporary capacity failures are retried. Validation and authorization errors
// still reach the caller so the user can act on them.
export function raceAbort<T>(promise: Promise<T>, signal?: AbortSignal) {
  if (!signal) return promise;
  return new Promise<T>((resolve, reject) => {
    if (signal.aborted) {
      reject(signal.reason);
      return;
    }
    const onAbort = () => reject(signal.reason);
    signal.addEventListener("abort", onAbort, { once: true });
    promise
      .then(resolve, reject)
      .finally(() => signal.removeEventListener("abort", onAbort));
  });
}
export async function retryRequest<T>(
  operation: () => Promise<T>,
  {
    context,
    signal,
    beforeRetry,
    maxDelayMs = 30_000,
  }: {
    context: string;
    signal?: AbortSignal;
    beforeRetry?: () => Promise<void>;
    maxDelayMs?: number;
  },
): Promise<T> {
  let attempt = 0;
  let finishRetry: (() => void) | undefined;
  try {
    while (true) {
      signal?.throwIfAborted();
      try {
        if (attempt > 0 && beforeRetry) await raceAbort(beforeRetry(), signal);
        return await operation();
      } catch (error) {
        signal?.throwIfAborted();
        if (!(error instanceof ApiError)) throw error;
        const voiceProcessorBusy =
          error.status === 429 && error.message === "voice_processing_busy";
        if (voiceProcessorBusy) {
          finishRetry?.();
          finishRetry = undefined;
        } else {
          if (![0, 408, 425, 500, 502, 503, 504].includes(error.status)) throw error;
          finishRetry ??= beginConnectionRetry();
        }
        const delay = Math.min(1000 * 2 ** Math.min(attempt++, 5), maxDelayMs);
        if (import.meta.env.DEV)
          console.debug("[api] Retrying in the background", {
            context,
            attempt,
            delay,
            error,
          });
        await waitForRetry(delay, signal);
      }
    }
  } finally {
    finishRetry?.();
  }
}
function friendlyMessage(error: unknown) {
  if (error instanceof ApiError) {
    if (error.status === 401)
      return "Your session expired. Sign in to continue.";
    if (error.message === "onboarding_required")
      return "Choose your handle to continue.";
    if (error.message === "approval_required")
      return "Your account is awaiting approval.";
    if (error.message === "account_banned")
      return "Your account is banned.";
    if (error.message === "voice_too_short") return "Record at least 2 seconds.";
    if (error.message === "voice_chats_unavailable") return "Voice chats are not available right now.";
    if (error.message === "voice_chat_ended") return "This voice chat has ended.";
    if (error.message === "dm_call_ended") return "This call has ended.";
    if (error.message === "dm_call_nobody") return "Nobody in this chat can be called right now.";
    if (error.message === "dm_recipient_opted_out") return "This person has turned messages off.";
    if (error.message === "voice_chat_full") return "This voice chat is full.";
    if (error.message === "voice_chat_removed") return "The host removed you from this voice chat.";
    if (error.message === "voice_chat_not_found") return "This voice chat is not available.";
    if (error.message === "voice_chat_already_live") return "You already have a live voice chat. End it first.";
    if (error.message === "invalid_voice_chat_invitees") return "Pick at least one person who can join.";
    if (error.message === "vote_kick_unavailable") return "A vote needs at least two other people in the chat.";
    if (error.message === "not_in_voice_chat") return "Join the voice chat first.";
    if (error.message === "not_voice_chat_host") return "Only the host can do that.";
    if (error.message === "invalid_post_image")
      return "Choose a static JPEG, PNG, or WebP image.";
    if (error.message === "post_image_rejected")
      return "This image was flagged as NSFW and could not be attached.";
    if (error.message === "post_image_check_unavailable" || error.message === "post_image_busy")
      return "Image screening is temporarily unavailable. Try choosing the image again.";
    if (error.message === "post_image_draft_limit")
      return "You have too many unsent images. Remove some or publish your draft.";
    if (error.message === "invalid_post_image_selection")
      return "An image attachment expired or was removed. Choose the images again.";
    if (error.message === "post_draft_limit")
      return "You have too many drafts. Delete some to save another.";
    if (error.message === "invalid_draft_attachment")
      return "An image in this draft expired or was removed. Choose the images again.";
    if (error.message === "draft_not_found")
      return "This draft no longer exists.";
    if (error.status === 413 && error.endpoint?.includes("/api/post-images"))
      return "Images can be up to 8 MB each.";
    if (error.message === "voice_too_long") return "Voice messages can be at most 10 minutes long.";
    if (error.message === "audio_too_short") return "Audio files must be at least 2 seconds long.";
    if (error.message === "audio_too_long") return "Audio files can be at most 10 minutes long.";
    if (error.message === "invalid_audio" || error.message === "audio_format_required")
      return "This file could not be read. Choose an MP3, WAV, FLAC, or M4A file.";
    if (error.status === 413 && error.endpoint?.includes("/api/voices/audio"))
      return "Audio files can be up to 50 MB.";
    if (error.message === "invalid_voice" || error.message === "voice_audio_required")
      return "This recording could not be read. Please record it again.";
    if (error.message === "voice_job_not_found") return "This recording expired. Please record it again.";
    if (error.message === "invalid_voice_selection")
      return "This recording expired or was already used. Please record it again.";
    if (error.status === 413 && error.endpoint?.includes("/api/voices"))
      return "This recording exceeds the 20 MB upload limit. Please record a shorter message.";
    if (error.message === "edit_window_expired")
      return "The 15-minute edit window has expired.";
    if (error.message === "profile_not_found")
      return "This profile does not exist.";
    if (error.message === "invalid_profile")
      return "Check your profile details, then try again.";
    if (error.message === "paint_not_owned")
      return "You do not own this paint.";
    if (error.message === "paint_not_found" || error.message === "invalid_paint")
      return "This paint is no longer available.";
    if (error.message === "gif_search_limit")
      return "GIF search limit reached. Try again later.";
    if (error.message === "gif_search_unavailable")
      return "GIF search is temporarily unavailable. Try again.";
    if (error.message === "invalid_gif_selection")
      return "This GIF selection expired. Search and select it again.";
    if (error.message === "klipy_not_configured")
      return "GIF search is not configured yet.";
    if (error.message === "song_search_limit")
      return "Song search limit reached. Try again later.";
    if (error.message === "song_service_busy")
      return "Song search is busy right now. Try again in a moment.";
    if (error.message === "song_service_unavailable")
      return "Song search is temporarily unavailable. Try again.";
    if (error.message === "song_not_found" || error.message === "invalid_song_selection" || error.message === "invalid_draft_song")
      return "This song is no longer available. Search and select it again.";
    if (error.message === "invalid_banner")
      return "Choose a JPEG, PNG, AVIF, WebP or GIF under 10 MB. Animated images must have no more than 120 frames.";
    if (error.message === "avatar_storage_not_configured")
      return "Profile picture uploads are not configured yet.";
    if (error.message === "avatar_not_found")
      return "This picture is no longer available.";
    if (error.message === "avatar_storage_unavailable")
      return "Picture storage is temporarily unavailable. Please try again.";
    if (
      error.message === "invalid_avatar" ||
      error.message === "avatar_png_required"
    )
      return "This picture could not be saved. Choose another image.";
    if (error.status === 413)
      return "This picture is too large. Choose a smaller image.";
    if (error.message === "post_not_found")
      return "This post no longer exists.";
    if (error.message === "invalid_pin")
      return "Only your own top-level posts can be pinned. Replies can't.";
    if (error.message === "invalid_profile_link")
      return "That isn't a profile link we recognise. Paste the link to your profile page.";
    if (error.message === "connection_already_connected")
      return "This account is already connected. Disconnect it first to change it.";
    if (error.message === "invalid_domain")
      return "Enter a domain you own, such as example.com.";
    if (error.message === "domain_taken")
      return "Another account has already verified this domain.";
    if (error.message === "domain_exists") return "You already added this domain.";
    if (error.message === "domain_limit") return "You can connect up to 10 domains.";
    if (error.message === "translate_unavailable") return "Translation isn't available right now.";
    if (error.message === "translate_limit") return "You've translated a lot recently. Try again in a few minutes.";
    if (error.message === "translate_busy") return "Translation is busy. Try again in a moment.";
    if (error.message === "translate_unsupported") return "This language isn't supported for translation.";
    if (error.message === "invite_limit_reached") return "You have no invites left.";
    if (error.message === "invite_invalid") return "This invite link is invalid, expired or already used.";
    if (error.message === "invite_not_found") return "This invite no longer exists.";
    if (error.message === "already_approved") return "Your account is already approved.";
    if (error.message === "domain_not_found") return "This domain is no longer in your list.";
    if (error.message === "domain_record_missing")
      return "We couldn't find the TXT record yet. DNS changes can take a few minutes to appear.";
    if (error.message === "domain_connect_unsupported")
      return "Your DNS provider doesn't offer one-click setup for ysocial. Add the TXT record by hand instead.";
    if (error.message === "domain_connect_unavailable")
      return "Your DNS provider didn't answer. Try again, or add the TXT record by hand.";
    if (error.message === "invalid_poll_option")
      return "Choose an option from this poll.";
    if (error.message === "invalid_topic") return "This isn't a valid topic.";
    if (error.message === "invalid_search")
      return "This search isn't valid. Try something shorter.";
    if (error.message === "invalid_confirmation")
      return "That doesn't match your handle.";
    if (error.message === "protected_account")
      return "This account can't be deleted here. Ask another admin to remove it.";
    if (error.message === "retry_account_changed")
      return "Sign in to the original account before retrying this action.";
    if (error.message === "blocked")
      return "You can't interact with this account because one of you blocked the other.";
    if (error.message === "own_content")
      return "You can't report your own content.";
    if (error.message === "report_rate_limited")
      return "You've sent a lot of reports recently. Try again in a few minutes.";
    if (error.message === "contact_rate_limited")
      return "You've sent several messages recently. Try again in a few minutes.";
    if (error.message === "invalid_contact_message")
      return "Write a message of at least 10 characters. If you add an email address, check that it is valid.";
    if (error.message === "illegal_notice_incomplete")
      return `Explain why the content is illegal (at least ${illegalDetailsMin} characters) and confirm the statement.`;
    if (error.message === "notifier_contact_required")
      return "Add your name and email address. They are only optional for reports of child sexual abuse material.";
    if (error.message === "invalid_report_url")
      return "Paste a link to a ysocial post or profile.";
    if (error.message === "export_rate_limited")
      return "You requested an export recently. Try again in 15 minutes.";
    if (error.message === "already_appealed")
      return "You already appealed this decision.";
    if (error.message === "appeal_window_closed")
      return "The six month appeal window for this decision has closed.";
    if (error.message === "terms_required")
      return "Confirm your age and accept the terms to continue.";
    if (error.message === "upload_rejected")
      return "This file can't be uploaded.";
    if (error.message === "safety_check_unavailable")
      return "Uploads are paused for a moment. Try again shortly.";
    if (error.message === "dm_message_not_found")
      return "This message is no longer available.";
    if (error.message === "post_id_conflict")
      return "This post was already sent with different content. Reload to view it.";
    if (error.status === 409)
      return error.message === "already_onboarded"
        ? "Your account is already set up. Reload to continue."
        : "That handle is taken. Choose another.";
    if (error.status === 0)
      return "You seem to be offline. Check your connection and try again.";
    if (error.status === 408)
      return "The server took too long to answer. Check your connection and try again.";
    if (error.status === 403) return "You don't have permission to do that.";
    if (error.status === 404)
      return "We couldn't find what you were looking for.";
    if (error.status === 429)
      return "Too many requests. Wait a moment, then try again.";
    if (error.status >= 500)
      return "Something went wrong on our side. Please try again in a moment.";
    return "Something went wrong. Please try again.";
  }
  if (error instanceof z.core.$ZodError)
    return "We got an unexpected answer from the server. Please try again.";
  return "Something went wrong. Please try again.";
}
/** User-facing text for any failure, ending in a trace code developers can search for. */
export function errorMessage(error: unknown) {
  // A caller's own deadline rejects with the signal's reason instead of an ApiError.
  if (error instanceof DOMException && error.name === "TimeoutError")
    error = new ApiError(408, "request_timeout");
  const message = friendlyMessage(error);
  const code =
    error instanceof ApiError
      ? error.traceCode
      : error instanceof z.core.$ZodError
        ? "YS-0002"
        : "YS-0003";
  return `${message} (${code})`;
}
export async function sendRequest<T>(
  path: string,
  schema: z.ZodMiniType<T>,
  method = "GET",
  body?: unknown,
  signal?: AbortSignal,
  headers?: Record<string, string>,
): Promise<T> {
  const response = await fetch(path, {
    method,
    credentials: "same-origin",
    cache: "no-store",
    signal,
    headers:
      body === undefined
        ? headers
        : {
            ...headers,
            "Content-Type":
              body instanceof Blob
                ? body.type || "application/octet-stream"
                : "application/json",
          },
    body:
      body === undefined
        ? undefined
        : body instanceof Blob
          ? body
          : JSON.stringify(body),
  }).catch((error: unknown) => {
    if (signal?.reason instanceof DOMException && signal.reason.name === "TimeoutError")
      throw new ApiError(408, "request_timeout", `${method} ${path}`);
    signal?.throwIfAborted();
    if (error instanceof TypeError)
      throw new ApiError(0, "network_unavailable");
    throw error;
  });
  if (!response.ok) {
    const parsed = z
      .object({ error: z.string() })
      .safeParse(await response.json().catch(() => null));
    const error = new ApiError(
      response.status,
      // A body that is not our JSON error shape means a proxy or an
      // unexpected route answered, not the API itself.
      parsed.success ? parsed.data.error : "unexpected_response",
      `${method} ${path}`,
    );
    console.error(`[ysocial] ${error.traceCode}`, error.endpoint);
    throw error;
  }
  const data: unknown = response.status === 204 ? undefined : await response.json().catch(() => {
    if (signal?.reason instanceof DOMException && signal.reason.name === "TimeoutError")
      throw new ApiError(408, "request_timeout", `${method} ${path}`);
    signal?.throwIfAborted();
    throw new ApiError(502, "unexpected_response", `${method} ${path}`);
  });
  return schema.parse(data);
}
function request<T>(
  path: string,
  schema: z.ZodMiniType<T>,
  method = "GET",
  body?: unknown,
  signal?: AbortSignal,
  headers?: Record<string, string>,
): Promise<T> {
  const send = () => sendRequest(path, schema, method, body, signal, headers);
  // GIF search uses POST but is a read. Writes opt in at their owner, where
  // account checks and stable post IDs make replay safe.
  return method === "GET" || path === "/api/banners/gifs/search"
    ? retryRequest(send, { context: `${method} ${path}`, signal })
    : send();
}
export function timeoutSignal(ms: number) {
  const controller = new AbortController();
  setTimeout(
    () => controller.abort(new DOMException("Timed out", "TimeoutError")),
    ms,
  );
  return controller.signal;
}
function attemptSignal(ms: number, signal?: AbortSignal) {
  const timeout = timeoutSignal(ms);
  return signal ? AbortSignal.any([signal, timeout]) : timeout;
}
export const postImageUrl = (id: string) => `/api/post-images/${encodeURIComponent(id)}`;
export const api = {
  uploadPostImage: (file: File, signal: AbortSignal) =>
    sendRequest("/api/post-images", uploadedImageSchema, "POST",
      file.slice(0, file.size, "application/octet-stream"), attemptSignal(45_000, signal), {
        "X-Post-Image-Name": encodeURIComponent(Array.from(file.name).slice(0, 255).join("")),
      }),
  discardPostImage: (id: string) =>
    sendRequest(postImageUrl(id), z.undefined(), "DELETE", undefined, AbortSignal.timeout(10_000)),
  githubSettings: (signal?: AbortSignal): Promise<GithubSettings> => LinkedAccountsApi.github(signal),
  connectGithub: async (returnTo?: "profile" | "settings"): Promise<{ url: string }> => ({
    url: await LinkedAccountsApi.connectGithub(returnTo),
  }),
  twitchLive: async (handles: string[], signal?: AbortSignal): Promise<{ live: Record<string, { login: string }> }> => {
    const live: Record<string, string> = await LinkedAccountsApi.twitchLive(handles, signal);
    return { live: Object.fromEntries(Object.entries(live).map(([handle, login]) => [handle, { login }])) };
  },
  linkedAccounts: async (signal?: AbortSignal): Promise<{ providers: ProviderState[] }> => ({
    providers: await LinkedAccountsApi.providers(signal),
  }),
  connectProvider: async (provider: string, returnTo: "profile" | "settings"): Promise<{ url: string }> => ({
    url: await LinkedAccountsApi.connect(provider, returnTo),
  }),
  disconnectProvider: (provider: string): Promise<void> => LinkedAccountsApi.disconnect(provider),
  setProviderVisibility: async (provider: ConnectionProviderName, displayOnProfile: boolean): Promise<{ connection: LinkedAccount }> => ({
    connection: await LinkedAccountsApi.setVisible(provider, displayOnProfile),
  }),
  linkProvider: async (provider: string, url: string): Promise<{ connection: LinkedAccount }> => ({
    connection: await LinkedAccountsApi.link(provider, url),
  }),
  translatePost: (id: string, target: string, signal?: AbortSignal): Promise<Translation> =>
    PostsApi.translate(id, target, signal),
  invites: (signal?: AbortSignal): Promise<InviteList> => InvitesApi.list(signal),
  createInvite: (): Promise<Invite> => InvitesApi.create(),
  discardSignup: () => request("/auth/me", z.undefined(), "DELETE"),
  revokeInvite: (id: string): Promise<void> => InvitesApi.revoke(id),
  checkInvite: (code: string, signal?: AbortSignal): Promise<InviteCheck> => InvitesApi.check(code, signal),
  redeemInvite: (code: string): Promise<void> => InvitesApi.redeem(code),
  domains: (signal?: AbortSignal): Promise<{ domains: OwnedDomain[]; max: number }> => LinkedAccountsApi.domains(signal),
  addDomain: async (domain: string): Promise<{ domain: OwnedDomain }> => ({ domain: await LinkedAccountsApi.addDomain(domain) }),
  verifyDomain: async (id: string): Promise<{ domain: OwnedDomain }> => ({ domain: await LinkedAccountsApi.verifyDomain(id) }),
  removeDomain: (id: string): Promise<void> => LinkedAccountsApi.removeDomain(id),
  setDomainVisibility: async (id: string, displayOnProfile: boolean): Promise<{ domain: OwnedDomain }> => ({
    domain: await LinkedAccountsApi.setDomainVisible(id, displayOnProfile),
  }),
  domainConnect: (id: string): Promise<{ url: string; provider: string | null }> => LinkedAccountsApi.domainConnect(id),
  disconnectGithub: (): Promise<void> => LinkedAccountsApi.disconnectGithub(),
  setGithubVisibility: async (displayOnProfile: boolean): Promise<Pick<GithubSettings, "github">> => ({
    github: await LinkedAccountsApi.setGithubVisible(displayOnProfile),
  }),
  pronounRecommendations: (signal?: AbortSignal): Promise<PronounRecommendations> => AccountApi.pronounSuggestions(signal),
  notifications: (cursor?: string, unread = false, signal?: AbortSignal): Promise<NotificationPage> =>
    NotificationsApi.list(cursor, unread, signal),
  readNotification: (id: string): Promise<void> => NotificationsApi.markRead(id),
  readAllNotifications: (through: string): Promise<void> => NotificationsApi.markAllRead(through),
  pushConfig: (endpoint?: string, signal?: AbortSignal): Promise<PushConfig> =>
    NotificationSettingsApi.pushConfig(endpoint, signal),
  subscribePush: (subscription: PushSubscriptionJSON): Promise<void> => NotificationSettingsApi.subscribe(subscription),
  dismissNotificationPrompt: (): Promise<void> => NotificationSettingsApi.dismissPushPrompt(),
  setNotificationContentHidden: (hideContent: boolean): Promise<void> => NotificationSettingsApi.setContentHidden(hideContent),
  notificationPreferences: async (signal?: AbortSignal): Promise<NotificationPreferences> => ({
    mutedKinds: await NotificationSettingsApi.muted(signal),
  }),
  setNotificationPreference: async (kind: NotificationPreferenceKind, enabled: boolean): Promise<NotificationPreferences> => ({
    mutedKinds: await NotificationSettingsApi.setEnabled(kind, enabled),
  }),
  unsubscribePush: (endpoint: string): Promise<void> => NotificationSettingsApi.unsubscribe(endpoint),
  handleAvailability: async (handle: string, signal?: AbortSignal): Promise<{ available: boolean }> => ({
    available: await AccountApi.handleAvailable(handle, signal),
  }),
  updateProfile: (profile: Partial<ProfileDetails>, signal?: AbortSignal): Promise<ProfileDetails> =>
    AccountApi.updateProfile(profile, signal),
  deleteAccount: (handle: string): Promise<void> => AccountApi.deleteAccount(handle),
  operator: (signal?: AbortSignal): Promise<Operator> => LegalApi.operator(signal),
  moderationNotices: (signal?: AbortSignal): Promise<ModerationNotices> => ModerationApi.notices(signal),
  markNoticesSeen: (): Promise<void> => ModerationApi.markSeen(),
  moderationDecision: (id: string, signal?: AbortSignal): Promise<ModerationDecision> => ModerationApi.decision(id, signal),
  appealDecision: (id: string, text: string): Promise<void> => ModerationApi.appeal(id, text),
  sendContact: (input: { name?: string; email?: string; message: string; website?: string }): Promise<void> =>
    ContactApi.send(input),
  publicReport: (input: PublicReportInput): Promise<PublicReportReceipt> => ReportsApi.reportPublicly(input),
  reportStatus: (token: string, signal?: AbortSignal): Promise<ReportStatus> => ReportsApi.status(token, signal),
  searchGifs: (query: string, page = 1, signal?: AbortSignal) =>
    request(
      "/api/banners/gifs/search",
      z.object({
        items: z.array(
          z.object({
            id: z.string(),
            title: z.string(),
            previewUrl: z.string(),
            width: z.optional(z.number()),
            height: z.optional(z.number()),
            url: z.string(),
            token: z.string(),
          }),
        ),
        hasNext: z.boolean(),
      }),
      "POST",
      { query, page },
      signal,
    ),
  searchSongs: (query: string, index = 0, signal?: AbortSignal) =>
    request(
      `/api/songs/search?q=${encodeURIComponent(query)}&index=${index}`,
      z.object({
        items: z.array(z.pick(songSchema, {
          id: true, title: true, artist: true, album: true, coverMd5: true,
          duration: true, explicit: true, hasPreview: true,
        })),
        nextIndex: z.nullable(z.int().check(z.nonnegative())),
      }),
      "GET",
      undefined,
      signal,
    ),
  selectSong: (id: number, signal?: AbortSignal) =>
    request(`/api/songs/${id}/select`, z.object({ song: songSchema }), "POST", undefined, signal),
  getSong: (id: number, signal?: AbortSignal) =>
    request(`/api/songs/${id}`, z.object({ song: songSchema }), "GET", undefined, signal),
  selectBannerGif: async (token: string, crop: BannerCrop, signal?: AbortSignal): Promise<{ bannerUrl: string }> => ({
    bannerUrl: await AccountApi.setBannerGif(token, crop, signal),
  }),
  uploadBanner: async (picture: Blob, crop: BannerCrop, signal?: AbortSignal): Promise<{ bannerUrl: string }> => ({
    bannerUrl: await AccountApi.uploadBanner(picture, crop, picture.type || undefined, signal),
  }),
  removeBanner: (signal?: AbortSignal): Promise<void> => AccountApi.removeBanner(signal),
  uploadAvatar: async (picture: Blob, signal?: AbortSignal): Promise<{ avatarUrl: string }> => ({
    avatarUrl: await AccountApi.uploadAvatar(picture, signal),
  }),
  recentAvatars: async (signal?: AbortSignal): Promise<{ avatars: { id: string; avatarUrl: string }[] }> => ({
    avatars: await AccountApi.recentAvatars(signal),
  }),
  selectRecentAvatar: async (id: string, signal?: AbortSignal): Promise<{ avatarUrl: string }> => ({
    avatarUrl: await AccountApi.selectRecentAvatar(id, signal),
  }),
  removeRecentAvatar: (id: string, signal?: AbortSignal): Promise<void> => AccountApi.deleteRecentAvatar(id, signal),
  posts: (
    cursor?: string,
    signal?: AbortSignal,
    topic?: string,
    search?: string,
  ) => {
    const query = new URLSearchParams();
    if (topic) query.set("topic", topic);
    if (search)
      for (const [key, value] of new URLSearchParams(search))
        query.set(key, value);
    if (cursor) query.set("cursor", cursor);
    return request(
      `/api/posts${query.size ? `?${query}` : ""}`,
      pageSchema,
      "GET",
      undefined,
      signal,
    );
  },
  following: (cursor?: string, signal?: AbortSignal, anchor?: string) => {
    const query = new URLSearchParams();
    if (anchor) query.set("anchor", anchor);
    if (cursor) query.set("cursor", cursor);
    return request(
      `/api/feed/following${query.size ? `?${query}` : ""}`,
      pageSchema,
      "GET",
      undefined,
      signal,
    );
  },
  postDrafts: (signal?: AbortSignal) =>
    request("/api/drafts", z.object({ drafts: z.array(postDraftSchema) }), "GET", undefined, signal),
  savePostDraft: (input: PostDraftInput, id?: string) =>
    request(
      id ? `/api/drafts/${encodeURIComponent(id)}` : "/api/drafts",
      postDraftSchema,
      id ? "PUT" : "POST",
      input,
      AbortSignal.timeout(15_000),
    ),
  deletePostDraft: (id: string) =>
    request(`/api/drafts/${encodeURIComponent(id)}`, z.undefined(), "DELETE", undefined, AbortSignal.timeout(10_000)),
  feedPreferences: (signal?: AbortSignal) =>
    request("/api/feed/preferences", feedPreferencesSchema, "GET", undefined, signal),
  setFeedPreferences: (personalize: boolean) =>
    request("/api/feed/preferences", feedPreferencesSchema, "PATCH", { personalize }, AbortSignal.timeout(10_000)),
  clearFeedActivity: () =>
    request("/api/feed/reset", z.object({ cleared: z.number() }), "POST", undefined, AbortSignal.timeout(15_000)),
  search: (query: string, signal?: AbortSignal) =>
    request(
      `/api/search?q=${encodeURIComponent(query)}`,
      z.object({
        users: z.array(searchUserSchema),
        topics: z.array(topicCountSchema),
        moreUsers: z.boolean(),
        moreTopics: z.boolean(),
      }),
      "GET",
      undefined,
      signal,
    ),
  searchUsers: (query: string, cursor?: string, signal?: AbortSignal) =>
    request(
      `/api/search?type=users&q=${encodeURIComponent(query)}${cursor ? `&cursor=${encodeURIComponent(cursor)}` : ""}`,
      z.object({
        users: z.array(searchUserSchema),
        nextCursor: z.nullable(z.string()),
      }),
      "GET",
      undefined,
      signal,
    ),
  searchTopics: (query: string, cursor?: string, signal?: AbortSignal) =>
    request(
      `/api/search?type=topics&q=${encodeURIComponent(query)}${cursor ? `&cursor=${encodeURIComponent(cursor)}` : ""}`,
      z.object({
        topics: z.array(topicCountSchema),
        nextCursor: z.nullable(z.string()),
      }),
      "GET",
      undefined,
      signal,
    ),
  /** The most used topics of the last 24 hours. */
  trendingTopics: (signal?: AbortSignal) =>
    request(
      "/api/topics",
      z.object({
        topics: z.array(topicCountSchema),
        windowHours: z.number(),
      }),
      "GET",
      undefined,
      signal,
    ),
  /** Existing topics starting with a prefix, for autocomplete. */
  suggestTopics: (prefix: string, signal?: AbortSignal) =>
    request(
      `/api/topics?prefix=${encodeURIComponent(prefix)}`,
      z.object({ topics: z.array(topicCountSchema) }),
      "GET",
      undefined,
      signal,
    ),
  topic: (name: string, signal?: AbortSignal) =>
    request(
      `/api/topics/${encodeURIComponent(name)}`,
      z.object({ topic: z.object({ name: z.string(), posts: z.number() }) }),
      "GET",
      undefined,
      signal,
    ),
  postPreview: async (id: string, signal: AbortSignal): Promise<{ post: Post }> => ({ post: await PostsApi.post(id, signal) }),
  websitePreviews: (id: string, offset: number, signal: AbortSignal): Promise<WebsitePreviews> =>
    PostsApi.linkPreviews(id, offset, signal),
  websitePreviewImage: (id: string, key: string): string => MediaUrl.linkPreviewImage(id, key),
  websitePreviewIcon: (id: string, key: string): string => MediaUrl.linkPreviewIcon(id, key),
  thread: (id: string, signal?: AbortSignal): Promise<Thread> => PostsApi.thread(id, signal),
  postEdits: (id: string, signal?: AbortSignal): Promise<{ versions: { content: string; at: string }[] }> =>
    PostsApi.edits(id, signal),
  postActivity: (
    id: string,
    type: "likes" | "reposts" | "quotes" | "voters",
    { cursor, signal, options }: { cursor?: string; signal?: AbortSignal; options?: readonly number[] },
  ): Promise<{ users: ActivityUser[]; nextCursor: string | null }> =>
    type === "voters"
      ? PostsApi.voters(id, [...(options ?? [])], cursor, signal)
      : PostsApi.activity(id, type, cursor, signal),
  mentionSuggestions: async (query: string, signal?: AbortSignal): Promise<{ users: User[] }> => ({
    users: await SuggestionsApi.mentions(query, signal),
  }),
  uploadVoice: (audio: Blob, id: string): Promise<VoiceDraft> =>
    VoicesApi.uploadVoice(audio, audio.type || "application/octet-stream", id),
  uploadAudio: (file: File, id: string): Promise<VoiceDraft> =>
    VoicesApi.uploadAudio(file, id, file.name, file.type || undefined),
  cancelVoiceJob: (id: string): Promise<void> => VoicesApi.cancelJob(id),
  discardVoice: (token: string): Promise<void> => VoicesApi.discard(token),
  publish: async (
    content: string,
    clientId?: string,
    gifToken?: string,
    poll?: PollDraft,
    quotedPostId?: string,
    voiceToken?: string,
    attachmentIds?: string[],
    signal?: AbortSignal,
    songId?: number,
    voiceChat?: VoiceChatInput,
  ): Promise<{ post: Post }> => ({
    post: await PostsApi.publish({
      content,
      clientId,
      gifToken,
      voiceToken,
      songId,
      attachmentIds,
      poll,
      quotedPostId,
      voiceChat,
    }, signal),
  }),
  voiceChatsAvailable: async (): Promise<{ available: boolean }> => ({
    available: await VoiceChatsApi.available(timeoutSignal(10_000)),
  }),
  dmCalls: (signal?: AbortSignal) =>
    request("/api/dms/calls", z.object({ calls: z.array(dmCallSchema) }), "GET", undefined, signal),
  dmCallJoin: (conversationId: string, start: boolean, signal?: AbortSignal) =>
    request(`/api/dms/conversations/${conversationId}/call`, dmCallTicketSchema, "POST", { start }, attemptSignal(15_000, signal)),
  declineDmCall: (conversationId: string) =>
    request(`/api/dms/conversations/${conversationId}/call/decline`, z.undefined(), "POST", {}, attemptSignal(15_000)),
  leftDmCall: (conversationId: string) =>
    request(`/api/dms/conversations/${conversationId}/call/left`, z.undefined(), "POST", {}, attemptSignal(15_000)),
  setDmCallDeafened: (conversationId: string, deafened: boolean) =>
    request(`/api/dms/conversations/${conversationId}/call/deafen`, z.undefined(), "POST", { deafened }, attemptSignal(15_000)),
  setDmCallWatching: (conversationId: string, watching: string[]) =>
    request(`/api/dms/conversations/${conversationId}/call/watching`, z.undefined(), "POST", { watching }, attemptSignal(15_000)),
  presenceStatus: (signal?: AbortSignal) =>
    request("/api/presence", z.object({ status: presenceStatusSchema }), "GET", undefined, signal),
  setPresenceStatus: (status: PresenceStatus) =>
    request("/api/presence", z.object({ status: presenceStatusSchema }), "PUT", { status }),
  presenceSeen: (away: boolean) =>
    request("/api/presence/seen", z.undefined(), "POST", { away }, attemptSignal(10_000)),
  presenceUsers: (ids: string[], signal?: AbortSignal) =>
    request(
      `/api/presence/users?ids=${ids.join(",")}`,
      z.object({ statuses: z.record(z.string(), presenceStatusSchema), mobile: z.optional(z.array(z.string())) }),
      "GET",
      undefined,
      signal,
    ),
  voiceChat: (postId: string, signal?: AbortSignal): Promise<VoiceChatState> => VoiceChatsApi.state(postId, signal),
  voiceChatToken: (postId: string, signal?: AbortSignal): Promise<{ url: string; token: string; expiresAt: string }> =>
    VoiceChatsApi.join(postId, signal),
  endVoiceChat: (postId: string): Promise<void> => VoiceChatsApi.end(postId),
  removeFromVoiceChat: (postId: string, userId: string): Promise<void> => VoiceChatsApi.remove(postId, userId),
  setVoiceChatDeafened: (postId: string, deafened: boolean): Promise<void> => VoiceChatsApi.setDeafened(postId, deafened),
  setVoiceChatWatching: (postId: string, watching: string[]): Promise<void> => VoiceChatsApi.setWatching(postId, watching),
  hostMuteInVoiceChat: (postId: string, userId: string, muted: boolean): Promise<void> =>
    VoiceChatsApi.setMuted(postId, userId, muted),
  voteToKickFromVoiceChat: (
    postId: string,
    userId: string,
    vote: boolean,
  ): Promise<{ votes: number; needed: number; kicked: boolean }> => VoiceChatsApi.voteToKick(postId, userId, vote),
  replies: (id: string, cursor?: string, signal?: AbortSignal): Promise<PostPage> => PostsApi.replies(id, cursor, signal),
  reply: async (
    id: string,
    content: string,
    clientId?: string,
    gifToken?: string,
    poll?: PollDraft,
    voiceToken?: string,
    attachmentIds?: string[],
    signal?: AbortSignal,
    songId?: number,
  ): Promise<{ post: Post }> => ({
    post: await PostsApi.publishReply(id, {
      content,
      clientId,
      gifToken,
      voiceToken,
      songId,
      attachmentIds,
      poll,
    }, signal),
  }),
  vote: async (id: string, optionIndex: number): Promise<{ poll: Poll }> => ({ poll: await PostsApi.vote(id, optionIndex) }),
  postStates: (ids: string[], signal: AbortSignal): Promise<{ viewerId: string | null; posts: Post[]; hiddenIds: string[] }> =>
    PostsApi.states(ids, signal),
  pollResults: (
    ids: string[],
    signal: AbortSignal,
  ): Promise<{ viewerId: string | null; results: { id: string; poll: Poll }[] }> => PostsApi.pollResults(ids, signal),
  like: (id: string, liked: boolean): Promise<{ likes: number; liked: boolean }> =>
    liked ? PostsApi.like(id) : PostsApi.unlike(id),
  repost: (
    id: string,
    reposted: boolean,
    audience: RepostAudience = "public",
  ): Promise<{ reposts: number; reposted: boolean; repostAudience: RepostAudience | null }> =>
    reposted ? PostsApi.repost(id, audience) : PostsApi.unrepost(id),
  save: (id: string, saved: boolean): Promise<{ saved: boolean }> => (saved ? PostsApi.save(id) : PostsApi.unsave(id)),
  pin: (id: string, pinned: boolean): Promise<{ pinned: boolean; previousPinnedId: string | null }> =>
    pinned ? PostsApi.pin(id) : PostsApi.unpin(id),
  savedPosts: (cursor?: string, signal?: AbortSignal): Promise<PostPage> => PostsApi.saved(cursor, signal),
  edit: async (id: string, content: string): Promise<{ post: Post }> => ({ post: await PostsApi.edit(id, content) }),
  delete: (id: string): Promise<void> => PostsApi.remove(id),
  follow: (
    handle: string,
    following: boolean,
  ): Promise<{ isFollowing: boolean; isFollowedBy: boolean; followerCount: number }> =>
    following ? ProfilesApi.follow(handle) : ProfilesApi.unfollow(handle),
  connections: (
    handle: string,
    list: "followers" | "following",
    { cursor, signal }: { cursor?: string; signal?: AbortSignal },
  ): Promise<{ users: ConnectionUser[]; nextCursor: string | null }> =>
    ProfilesApi.connections(handle, list, cursor, signal),
  blocks: (signal?: AbortSignal): Promise<{ users: (User & { blockedAt: string })[] }> => BlocksApi.blocked(signal),
  block: (handle: string, blocked: boolean): Promise<{ blocking: boolean }> =>
    blocked ? BlocksApi.block(handle) : BlocksApi.unblock(handle),
  report: ({ target, ...input }: ReportInput): Promise<{ status: "reported" | "already_reported"; reference: string | null }> =>
    ReportsApi.report(target, input),
  profileCard: (handle: string, signal?: AbortSignal): Promise<ProfileCard> => ProfilesApi.card(handle, signal),
  profile: (handle: string, signal?: AbortSignal): Promise<Profile> => ProfilesApi.profile(handle, signal),
  profileTimeline: (handle: string, tab: ProfileTab, cursor: string, signal?: AbortSignal): Promise<ProfileTimelinePage> =>
    ProfilesApi.timeline(handle, tab, cursor, signal),
};
