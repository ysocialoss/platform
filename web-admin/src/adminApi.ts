import { useEffect, useState } from 'react'
import { AccountApi, AdminContentApi, AdminDashboardApi, AdminModerationApi, AdminUsersApi, ApiError } from '@ysocialoss/shared'
import { z } from 'zod'
import type { Ground } from './ground'

export const roles = ['admin', 'moderator', 'user'] as const
export type AdminRole = (typeof roles)[number]
export type BadgeKey = 'moderator' | 'developer' | 'og' | 'bug-hunter' | 'community-contributor' | 'event-winner'
type BadgeFields = { tooltip: string; label: string; rare: boolean }
export type BadgePreset = BadgeFields & { key: BadgeKey }
export type UserBadge = BadgeFields & { id: string; key: BadgeKey | 'custom'; icon: string | null }
export type CnsStatus = {
  status: string
  restrictions: string[]
  reasonCode: string | null
  automated: boolean
  since: string | null
  expiresAt: string | null
}
export type AdminUser = { id: string; name: string; handle: string; joined: string; avatarUrl: string | null }
type AccountStatus = { cnsStatus: CnsStatus | null; bannedAt: string | null; banReason: string | null; canModerateAccount: boolean }
type Github = { login: string; contributionCount: number | null }
export type ManagedUser = AdminUser & AccountStatus & {
  bio: string
  pronouns: string
  role: AdminRole
  badges: UserBadge[]
  github: Github | null
  canEditRole: boolean
}
export type UserList = { users: ManagedUser[]; hasNextPage: boolean; canEditProfiles: boolean; canEditBadges: boolean }

export type ProfileChange =
  | { action: 'clearBio' | 'clearAvatar' | 'clearBanner' }
  | { action: 'changeUsername' | 'changeName' | 'changeBio' | 'changePronouns'; value: string }
export type PronounRecommendations = { languages: Record<string, string[]>; general: string[]; maxLength: number }
export type BulkProfileAction = 'changeName' | 'changeBio'
export type AccountAction = 'ban' | 'unban' | 'remove'
export type BadgeChange =
  | { action: 'add'; key: BadgeKey; tooltip?: string }
  | { action: 'remove'; id: string }

export type AdminPostGif = { url: string; title: string } | null
export type AdminPostSong = { id: number; title: string; artist: string; coverMd5: string | null } | null
type PostFields = {
  id: string
  authorId: string
  author: string
  content: string
  time: string
  gif: AdminPostGif
  song: AdminPostSong
  imageIds: string[]
  voiceUrl: string | null
  // "audio" is an uploaded MP3/WAV/FLAC file (served as Ogg/Opus); "voice" a recording.
  voiceKind: 'voice' | 'audio' | null
  voiceName: string | null
  hasPoll: boolean
  hiddenAt: string | null
}
export type AdminPost = PostFields & { kind: 'Post' | 'Reply' }
export type PostList = { posts: AdminPost[]; hasNextPage: boolean; canModerate: boolean; canSetVisibility: boolean }
export type PostQuery = Partial<Record<'q' | 'type' | 'author' | 'authorId' | 'period' | 'sort', string>> & { page: number }
export type PostAttachment = 'gif' | 'voice' | 'song' | 'images' | 'all'

export type ImageFlagPage = {
  flags: { id: string; uploaderId: string; handle: string; filename: string | null; confidence: number | null; createdAt: string }[]
  hasNextPage: boolean
  canRemove: boolean
}
export type AdminOverview = {
  metrics: { label: string; value: string; detail: string }[]
  recentUsers: AdminUser[]
  recentPosts: AdminPost[]
}
type UserDetail = AdminUser & AccountStatus & {
  kind: 'user'
  bio: string
  pronouns: string
  role: AdminRole
  badges: UserBadge[]
  github: Github | null
  canEditProfile: boolean
  canEditBadges: boolean
  canEditInvites: boolean
  invites: {
    allowance: number
    override: number | null
    used: number
    remaining: number
    invitedBy: { id: string; handle: string } | null
  } | null
  bannerUrl: string | null
  bannerCrop: { x: number; y: number; width: number; height: number } | null
  followerCount: number
  followingCount: number
  colour: string
  updatedAt: string
}
type PostDetail = PostFields & {
  kind: 'post'
  type: 'Post' | 'Reply'
  canRemove: boolean
  canSetVisibility: boolean
  parentId: string | null
  quotedPostId: string | null
  pollTitle: string | null
}
export type ModerationDetail = UserDetail | PostDetail
export type FeatureList = { features: { id: string; title: string; description: string }[] }
export type InviteDefault = {
  allowance: number
  standard: number
  changed: boolean
  customUsers: number
  followingUsers: number
  canEdit: boolean
}
const empty: AdminOverview = { metrics: [], recentUsers: [], recentPosts: [] }

export class AdminAccessError extends Error {}
export class AdminRoleRequiredError extends Error {
  constructor() {
    super('This action requires an admin role.')
  }
}

const requestErrors = new Map([
  ['independent_post_report_required', 'Open a report filed by another account to remove this post.'],
  ['avatar_png_required', 'Choose a PNG image for the avatar.'],
  ['invalid_avatar', 'Choose a valid static PNG image.'],
  ['invalid_banner', 'Choose a valid PNG, JPEG, WebP, GIF, or AVIF image.'],
  ['invalid_post_image', 'Choose a static JPEG, PNG, or WebP image.'],
  ['post_image_limit', 'A post can have at most four images.'],
  ['post_image_busy', 'Image uploads are busy. Try again shortly.'],
  ['post_image_rejected', 'The image did not pass the NSFW check.'],
  ['post_image_check_unavailable', 'The NSFW check is unavailable. Try again shortly.'],
  ['release_exists', 'A release with this tag already exists for this app.'],
  ['release_empty', 'This app has no unreleased entries to release.'],
  ['changelog_entry_released', 'This entry was already released and can no longer change.'],
  ['invalid_release', 'Enter a release tag of up to 128 characters.'],
  ['invalid_payment', 'Check the payment: amount with up to two decimals, a three-letter currency, and an end date on or after the first due date.'],
  ['payment_not_found', 'This payment was already deleted.'],
  ['ground_required', 'Choose a ground and describe the facts. The user receives them as the statement of reasons.'],
  ['invalid_ground', 'Choose a valid terms clause or legal ground and describe the facts.'],
  ['invalid_content','Use up to 2,000 characters and no more than two blank lines in a row. A post without attachments needs text.'],
])

const conflicts = new Map([
  ['reserved_username', 'This username is reserved.'],
  ['protected_account', 'This account is protected.'],
  ['account_banned', 'Unban this account before approving it.'],
  ['attachment_required', 'Removing these attachments would leave the post empty. Delete the post instead.'],
  ['Handle is already taken', 'That username is already taken.'],
  ['report_closed', 'This report was already handled.'],
  ['report_already_open', 'The reporter has another open report on this content.'],
  ['independent_review_required', 'Another staff member has to review an appeal against your own decision.'],
  ['appeal_closed', 'This appeal was already decided.'],
])

/** What to tell staff about a failed request. */
export function adminError(status: number, code: string): Error {
  if (status === 0) return new Error('Could not reach the API. Check your connection.')
  if (status === 401) return new AdminAccessError('Your session expired. Sign in again.')
  const message = requestErrors.get(code)
  if (message) return new Error(message)
  if (status === 403) {
    if (code === 'admin_required') return new AdminRoleRequiredError()
    if (code === 'invalid_origin') return new Error('The dashboard origin is not configured for moderation actions.')
    return new AdminAccessError('You do not have permission to access the admin dashboard.')
  }
  if (status === 409) return new Error(conflicts.get(code) ?? 'This role is protected.')
  if (status === 503) return new Error('Admin API unavailable. Check API configuration and database connectivity.')
  if (status === 404) return new Error('This item was not found.')
  return new Error(`API request failed (${status}).`)
}

/** Waits for a call to the shared library, whose failures it turns into errors for staff. */
export async function admin<T>(call: Promise<T>, toError = adminError): Promise<T> {
  try {
    return await call
  } catch (cause) {
    throw cause instanceof ApiError ? toError(cause.status, cause.code) : cause
  }
}

/** For routes the shared library does not cover: the payment calendar. */
export async function adminRequest(path: string, signal?: AbortSignal, options?: RequestInit): Promise<unknown> {
  const response = await fetch(path, { ...options, credentials: 'same-origin', signal, cache: 'no-store' })
  if (!response.ok) {
    const error = z.object({ error: z.string() }).safeParse(await response.json().catch(() => null))
    throw adminError(response.status, error.data?.error ?? '')
  }
  return response.status === 204 ? null : response.json()
}

export const loadUsers = (query: string, page: number, signal: AbortSignal): Promise<UserList> =>
  admin(AdminUsersApi.users(query, page, signal))

export const loadPronounRecommendations = (signal: AbortSignal): Promise<PronounRecommendations> =>
  admin(AccountApi.pronounSuggestions(signal))

export const loadBadgeOptions = (signal: AbortSignal): Promise<{ presets: BadgePreset[] }> =>
  admin(AdminUsersApi.badgeOptions(signal))

export const updateUserBadges = (id: string, change: BadgeChange): Promise<UserBadge[]> =>
  admin(change.action === 'add' ? AdminUsersApi.addBadge(id, change.key, change.tooltip) : AdminUsersApi.removeBadge(id, change.id))

export const updateUsersBadges = (
  ids: string[], action: 'add' | 'remove', key: BadgeKey, tooltip?: string,
): Promise<{ users: { id: string; badges: UserBadge[] }[]; skipped: number }> =>
  admin(action === 'add' ? AdminUsersApi.addBadges(ids, key, tooltip) : AdminUsersApi.removeBadges(ids, key))

export async function moderateAccount(id: string, change: { action: 'ban'; reason: string; ground: Ground } | { action: 'unban' | 'remove' }) {
  if (change.action === 'ban') await admin(AdminUsersApi.ban(id, change.reason, change.ground))
  else await admin(change.action === 'unban' ? AdminUsersApi.unban(id) : AdminUsersApi.remove(id))
}

export const setInviteAllowance = (id: string, allowance: number | null) => admin(AdminUsersApi.setInviteAllowance(id, allowance))

export const loadFeatures = (signal: AbortSignal): Promise<FeatureList> => admin(AdminDashboardApi.features(signal))

export const loadInviteDefault = (signal: AbortSignal): Promise<InviteDefault> => admin(AdminDashboardApi.inviteDefault(signal))

export const setInviteDefault = (allowance: number | null): Promise<InviteDefault> =>
  admin(AdminDashboardApi.setInviteDefault(allowance))

export const updateUserProfiles = (
  ids: string[], action: BulkProfileAction, value: string,
): Promise<Pick<ManagedUser, 'id' | 'name' | 'bio'>[]> =>
  admin(action === 'changeName' ? AdminUsersApi.setNames(ids, value) : AdminUsersApi.setBios(ids, value))

export const updateUserProfile = (id: string, change: ProfileChange, ground?: Ground): Promise<ManagedUser> =>
  admin(AdminUsersApi.updateProfile(id, change.action, 'value' in change ? change.value : null, ground))

/** The middle of a banner in the 3:1 shape it is shown in. */
async function bannerCrop(file: File) {
  const url = URL.createObjectURL(file)
  const image = new Image()
  try {
    image.src = url
    await image.decode()
    const aspect = image.naturalWidth / image.naturalHeight
    const width = Math.min(1, 3 / aspect)
    const height = Math.min(1, aspect / 3)
    return { x: (1 - width) / 2, y: (1 - height) / 2, width, height }
  } catch {
    throw new Error('Could not open this banner image.')
  } finally {
    URL.revokeObjectURL(url)
  }
}

export async function replaceUserProfileImage(id: string, kind: 'avatar' | 'banner', file: File): Promise<string> {
  return admin(kind === 'banner'
    ? AdminUsersApi.replaceBanner(id, file, file.type, await bannerCrop(file))
    : AdminUsersApi.replaceAvatar(id, file, file.type))
}

export const updateUserRoles = (ids: string[], role: AdminRole): Promise<Pick<ManagedUser, 'id' | 'role'>[]> =>
  admin(AdminUsersApi.setRoles(ids, role))

/** How a post's voice attachment is named in lists: "Voice message" or the uploaded file's name. */
export function voiceLabel(post: { voiceKind: 'voice' | 'audio' | null; voiceName: string | null }) {
  return post.voiceKind === 'audio' ? `Audio: ${post.voiceName || 'untitled'}` : 'Voice message'
}

export const loadPosts = (query: PostQuery, signal: AbortSignal): Promise<PostList> => admin(AdminContentApi.posts(query, signal))

export const loadModerationTarget = (kind: 'user' | 'post', id: string, signal: AbortSignal): Promise<ModerationDetail> =>
  admin(kind === 'user' ? AdminUsersApi.user(id, signal) : AdminContentApi.post(id, signal))

/** Hiding needs a ground. */
export const setPostVisibility = (id: string, hidden: boolean, ground?: Ground) =>
  admin(hidden ? AdminContentApi.hide(id, ground) : AdminContentApi.unhide(id))

export const editPost = (id: string, content: string, ground: Ground) => admin(AdminContentApi.edit(id, content, ground))

export const removePost = (id: string, ground: Ground) => admin(AdminContentApi.remove(id, ground))

export const removePostAttachment = (id: string, kind: PostAttachment, ground: Ground, imageId?: string) =>
  admin(AdminContentApi.removeAttachment(id, kind, ground, imageId))

/** Adds an image to a post, or puts it in the place of another one. */
export const uploadPostImage = (id: string, file: File, replacing?: string) =>
  admin(AdminContentApi.uploadImage(id, file, file.name, replacing))

export const loadImageFlags = (page: number, signal: AbortSignal): Promise<ImageFlagPage> => admin(AdminContentApi.flags(page, signal))

export function useAdminOverview(search: string | null, onAccessLost: () => void) {
  const [completed, setCompleted] = useState<{ search: string | null; revision: number; data: AdminOverview; error: string }>()
  const [revision, setRevision] = useState(0)
  useEffect(() => {
    if (search === '') return
    const controller = new AbortController()
    async function load() {
      try {
        const term = search?.replace(/^@/, '').trim() ?? ''
        const data: AdminOverview = await admin(AdminDashboardApi.overview(term, controller.signal))
        if (!controller.signal.aborted) setCompleted({ search, revision, data, error: '' })
      } catch (cause) {
        if (controller.signal.aborted) return
        if (cause instanceof AdminAccessError) onAccessLost()
        else setCompleted({
          search,
          revision,
          data: empty,
          error: cause instanceof Error ? cause.message : 'Could not load admin data.',
        })
      }
    }
    void load()
    return () => controller.abort()
  }, [search, revision, onAccessLost])
  const current = completed?.search === search && completed.revision === revision ? completed : undefined
  return {
    data: current?.data ?? empty,
    error: current?.error ?? '',
    loading: search !== '' && !current,
    refresh: () => setRevision(value => value + 1),
  }
}

const health = z.object({ checks: z.record(z.string(), z.object({ status: z.string() })) })
const serviceNames: Record<string, string> = { database: 'Database', r2: 'Media storage', cns: 'Login provider', klipy: 'GIF provider' }

export function useAdminHealth() {
  const [services, setServices] = useState<{ name: string; status: string }[] | null>(null)
  useEffect(() => {
    const controller = new AbortController()
    fetch('/health', { signal: controller.signal, cache: 'no-store' })
      .then(async response => {
        const { checks } = health.parse(await response.json())
        if (!controller.signal.aborted) {
          setServices(Object.entries(checks).map(([key, check]) => ({ name: serviceNames[key] ?? key, status: check.status })))
        }
      })
      .catch(() => {
        if (!controller.signal.aborted) setServices([{ name: 'API health', status: 'unavailable' }])
      })
    return () => controller.abort()
  }, [])
  return services
}

export const reportReasons = ['spam', 'harassment', 'hate', 'violence', 'sexual', 'self_harm', 'misinformation', 'impersonation', 'ai_generated', 'illegal', 'other'] as const
export const reportReasonLabels: Record<(typeof reportReasons)[number], string> = {
  spam: 'Spam', harassment: 'Harassment', hate: 'Hate speech', violence: 'Violence or threats', sexual: 'Sexual content',
  self_harm: 'Self-harm', misinformation: 'Misinformation', impersonation: 'Impersonation', ai_generated: 'AI-generated content', illegal: 'Illegal content', other: 'Other',
}
export type ReportReason = (typeof reportReasons)[number]
export type ReportSnapshot =
  | {
    type: 'post'
    kind: 'Post' | 'Reply' | 'Quote'
    authorHandle: string
    authorName: string
    content: string
    parentId: string | null
    quotedPostId: string | null
    gifUrl: string | null
    songTitle: string | null
    imageIds: string[]
    hasVoice: boolean
    pollTitle: string | null
    createdAt: string
  }
  | {
    type: 'user'
    handle: string
    displayName: string
    bio: string
    pronouns: string
    avatarUrl: string | null
    bannerUrl: string | null
  }
  | {
    type: 'message'
    peerHandle: string
    messages: { id: string; senderId: string; senderHandle: string; text: string; createdAt: string; reported: boolean }[]
  }
type ReportStatus = 'open' | 'resolved' | 'dismissed'
export type ReportRow = {
  id: string
  reporterId: string | null
  reporterHandle: string
  targetType: 'post' | 'user' | 'message'
  targetKey: string
  targetUserId: string | null
  targetHandle: string
  reason: ReportReason
  details: string
  snapshot: ReportSnapshot
  status: ReportStatus
  resolution: string | null
  note: string | null
  resolvedByHandle: string | null
  resolvedAt: string | null
  createdAt: string
  openOnTarget: number
  channel: 'in_app' | 'public'
  legalGround: string | null
  notifierName: string | null
  notifierEmail: string | null
  goodFaithAt: string | null
  escalatedAt: string | null
  escalationAuthority: string | null
  escalationRef: string | null
}
export type ReportPage = { reports: ReportRow[]; hasNextPage: boolean; canResolve: boolean; canAct: boolean }
export type ReportDetail = ReportRow & {
  related: Pick<ReportRow, 'id' | 'reporterHandle' | 'reporterId' | 'reason' | 'details' | 'status' | 'createdAt'>[]
  target: {
    exists: boolean
    owner: { id: string; handle: string; role: AdminRole; bannedAt: string | null; banReason: string | null } | null
    ownerReports: { total: number; actioned: number }
  }
  canResolve: boolean
  canAct: boolean
  canBan: boolean
  canRemoveContent: boolean
}
export type ReportQuery = Partial<Record<'status' | 'type' | 'reason' | 'sort' | 'targetUserId', string>> & { page: number }
export type ReportResolution = {
  decision: 'resolve' | 'dismiss'
  note?: string
  removeContent?: boolean
  clearProfile?: ('bio' | 'avatar' | 'banner' | 'name')[]
  ban?: { reason: string }
  ground?: Ground
}

export const loadReports = (query: ReportQuery, signal: AbortSignal): Promise<ReportPage> =>
  admin(AdminModerationApi.reports(query, signal))

export const loadReport = (id: string, signal: AbortSignal): Promise<ReportDetail> => admin(AdminModerationApi.report(id, signal))

export const resolveReport = (id: string, resolution: ReportResolution) => admin(AdminModerationApi.resolveReport(id, resolution))

export const escalateReport = (id: string, authority: string, reference: string) =>
  admin(AdminModerationApi.escalateReport(id, authority, reference))

export const reopenReport = (id: string) => admin(AdminModerationApi.reopenReport(id))
