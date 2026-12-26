import { AdminEventsApi, MediaUrl } from '@ysocialoss/shared'
import { admin, adminError } from './adminApi'

export const stageKinds = ['info', 'submission', 'review', 'voting', 'results'] as const
export type StageKind = (typeof stageKinds)[number]
export const stageKindLabels: Record<StageKind, string> = {
  info: 'Info',
  submission: 'Submissions open',
  review: 'Review',
  voting: 'Voting',
  results: 'Results',
}
export const stageKindHints: Record<StageKind, string> = {
  info: 'Nothing can be done yet. Use it for announcements and countdowns.',
  submission: 'Members can send, edit and withdraw entries.',
  review: 'Entries are frozen while moderators review them.',
  voting: 'Approved entries are public and members can vote.',
  results: 'Approved entries stay public and winners are shown.',
}

export const fieldTypes = ['text', 'longtext', 'url', 'image', 'select', 'checkbox'] as const
export type FieldType = (typeof fieldTypes)[number]
export const fieldTypeLabels: Record<FieldType, string> = {
  text: 'Short text',
  longtext: 'Long text',
  url: 'Link',
  image: 'Image',
  select: 'Choice',
  checkbox: 'Checkbox',
}

export type EventStage = { id: string; kind: StageKind; title: string; blurb: string; startsAt: string; endsAt: string }
export type EventImage = { id: string; width: number; height: number; blurhash: string | null }
export type EventField = {
  key: string
  label: string
  type: FieldType
  required: boolean
  help?: string | null
  maxLength?: number | null
  choices?: string[] | null
}
export type EventSettings = {
  maxSubmissionsPerUser: number
  votesPerUser: number | null
  showLiveCounts: boolean
  anonymize: boolean
  requireReview: boolean
  minAccountAgeDays: number
}

export const visibilities = ['draft', 'published', 'archived'] as const
export type Visibility = (typeof visibilities)[number]
export type Phase = 'upcoming' | 'live' | 'judging' | 'ended'

export type EventDetail = {
  now: string
  canEdit: boolean
  event: {
    id: string
    slug: string
    title: string
    tagline: string
    description: string
    rules: string
    reward: string
    visibility: Visibility
    settings: EventSettings
    fields: EventField[]
    cover: EventImage | null
    coverSquare: EventImage | null
    resultsPublished: boolean
  }
  stages: EventStage[]
  currentStageId: string | null
  nextStageId: string | null
  overridden: boolean
  phase: Phase
  submissionCount: number
  pendingCount: number
}

export type EventList = {
  canEdit: boolean
  events: {
    id: string
    slug: string
    title: string
    visibility: Visibility
    phase: Phase
    stageTitle: string | null
    submissionCount: number
    pendingCount: number
    resultsPublished: boolean
  }[]
}

type Author = { id: string; handle: string; displayName: string | null; avatarUrl: string | null } | null
type EntryData = Record<string, string | boolean>

export const submissionStatuses = ['pending', 'approved', 'rejected', 'withdrawn'] as const
export type SubmissionStatus = (typeof submissionStatuses)[number]

export type EventSubmission = {
  id: string
  status: SubmissionStatus
  data: EntryData
  reviewNote: string | null
  feedback: string | null
  reviewedAt: string | null
  createdAt: string
  updatedAt: string
  images: EventImage[]
  author: Author
  votes: number
}
export type SubmissionPage = { page: number; pageSize: number; total: number; submissions: EventSubmission[] }
export type RankedSubmission = {
  id: string
  data: EntryData
  images: EventImage[]
  author: Author
  votes: number
  place: number | null
  note: string | null
}
export type WinnersList = { canEdit: boolean; resultsPublishedAt: string | null; submissions: RankedSubmission[] }

export const phaseLabels: Record<Phase, string> = { upcoming: 'Upcoming', live: 'Live', judging: 'Judging', ended: 'Ended' }
export const phaseIntents: Record<Phase, 'none' | 'success' | 'warning'> = { upcoming: 'none', live: 'success', judging: 'warning', ended: 'none' }
export const visibilityIntents: Record<Visibility, 'none' | 'primary'> = { draft: 'none', published: 'primary', archived: 'none' }

const messages = new Map([
  ['event_not_found', 'This event was not found.'],
  ['event_slug_taken', 'Another event already uses this address.'],
  ['invalid_event', 'Check the event details and try again.'],
  ['invalid_event_stages', 'The stages overlap or end before they start.'],
  ['event_needs_stages', 'Add at least one stage before publishing.'],
  ['event_fields_locked', 'Entries already exist, so fields cannot be removed or change type.'],
  ['invalid_event_asset', 'That image does not belong to this event.'],
  ['event_not_deletable', 'Only draft events without entries can be deleted.'],
  ['submission_not_found', 'This entry was not found.'],
  ['submission_withdrawn', 'The author withdrew this entry.'],
  ['invalid_review', 'That review decision is not valid.'],
  ['feedback_required', 'Rejecting an entry needs a reason that the author will see.'],
  ['invalid_results', 'Choose approved entries and give each a placement.'],
  ['invalid_post_image', 'Choose a static JPEG, PNG, or WebP image.'],
  ['post_image_busy', 'Image uploads are busy. Try again shortly.'],
  ['post_image_rejected', 'The image did not pass the NSFW check.'],
  ['post_image_check_unavailable', 'The NSFW check is unavailable. Try again shortly.'],
])

function eventError(status: number, code: string): Error {
  const message = messages.get(code)
  if (message) return new Error(message)
  return status === 409 ? new Error('API request failed (409).') : adminError(status, code)
}
const call = <T>(promise: Promise<T>): Promise<T> => admin(promise, eventError)

export const loadEvents = (signal: AbortSignal): Promise<EventList> => call(AdminEventsApi.list(signal))

export const loadEvent = (id: string, signal: AbortSignal): Promise<EventDetail> => call(AdminEventsApi.detail(id, signal))

export const createEvent = (slug: string, title: string): Promise<EventDetail> => call(AdminEventsApi.create(slug, title))

export type EventChanges = Partial<{
  title: string
  tagline: string
  description: string
  rules: string
  reward: string
  visibility: Visibility
  settings: EventSettings
  fields: EventField[]
  coverAssetId: string | null
  coverSquareAssetId: string | null
}>

export const updateEvent = (id: string, changes: EventChanges): Promise<EventDetail> => call(AdminEventsApi.update(id, changes))

export const deleteEvent = (id: string) => call(AdminEventsApi.remove(id))

export type StageInput = { id?: string; kind: StageKind; title: string; blurb: string; startsAt: string; endsAt: string }

export const saveStages = (id: string, stages: StageInput[]): Promise<EventDetail> => call(AdminEventsApi.saveStages(id, stages))

export const setStageOverride = (id: string, stageId: string | null): Promise<EventDetail> =>
  call(AdminEventsApi.setStageOverride(id, stageId))

export const uploadEventImage = (id: string, file: File): Promise<EventImage> => call(AdminEventsApi.uploadImage(id, file, file.name))

export const assetUrl = (eventId: string, assetId: string): string => MediaUrl.adminEventAsset(eventId, assetId)
export const submissionImageUrl = (eventId: string, submissionId: string, imageId: string): string =>
  MediaUrl.adminEventImage(eventId, submissionId, imageId)

export function previewImageUrl(eventId: string, slug: string, url: string) {
  const match = new RegExp(`^/api/events/${slug}/assets/([0-9a-f-]{36})$`).exec(url)
  return match ? assetUrl(eventId, match[1]) : url
}

export const publicAssetPath = (slug: string, assetId: string): string => MediaUrl.eventAsset(slug, assetId)

export const loadSubmissions = (
  id: string, status: SubmissionStatus | null, page: number, signal: AbortSignal,
): Promise<SubmissionPage> => call(AdminEventsApi.submissions(id, status, page, signal))

export type ReviewDecision = { status: 'pending' | 'approved' | 'rejected'; reviewNote: string | null; feedback: string | null }

export const reviewSubmission = (id: string, submissionId: string, decision: ReviewDecision) =>
  call(AdminEventsApi.review(id, submissionId, decision))

export const loadWinners = (id: string, signal: AbortSignal): Promise<WinnersList> => call(AdminEventsApi.ranking(id, signal))

export type WinnerInput = { submissionId: string; place: number; note: string | null }

export const publishWinners = (
  id: string, results: WinnerInput[], badgeMaxPlace: number | null, badgeReason: string | null,
): Promise<{ skippedBadges: number; submissions: RankedSubmission[] }> =>
  call(AdminEventsApi.publishWinners(id, { results, badgeMaxPlace, badgeReason }))

export const unpublishWinners = (id: string) => call(AdminEventsApi.unpublishWinners(id))
