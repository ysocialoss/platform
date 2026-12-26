import { ApiError, EventsApi, MediaUrl } from "@ysocialoss/shared";
import { errorMessage } from "@/lib/api";
import type { User } from "@/lib/shared-types";

export type StageKind = "info" | "submission" | "review" | "voting" | "results";
export type Phase = "upcoming" | "live" | "judging" | "ended";
export type SubmissionStatus = "pending" | "approved" | "rejected" | "withdrawn";
export type EntryData = Record<string, string | boolean>;
export type EventImage = { id: string; width: number; height: number; blurhash: string | null };

export type EventStage = {
  id: string;
  kind: StageKind;
  title: string;
  blurb: string;
  startsAt: string;
  endsAt: string;
};

export type EventField = {
  key: string;
  label: string;
  type: "text" | "longtext" | "url" | "image" | "select" | "checkbox";
  required: boolean;
  help: string | null;
  maxLength: number | null;
  choices: string[] | null;
};

export type EventSummary = {
  slug: string;
  title: string;
  tagline: string;
  cover: EventImage | null;
  coverSquare: EventImage | null;
  phase: Phase;
  stage: { kind: StageKind; title: string; endsAt: string | null } | null;
  startsAt: string | null;
  endsAt: string | null;
};

export type OwnSubmission = {
  id: string;
  status: SubmissionStatus;
  data: EntryData;
  feedback: string | null;
  createdAt: string;
  updatedAt: string;
  images: EventImage[];
};

export type EventDetail = {
  now: string;
  event: {
    id: string;
    slug: string;
    title: string;
    tagline: string;
    description: string;
    rules: string;
    reward: string;
    visibility: "published" | "archived";
    settings: {
      maxSubmissionsPerUser: number;
      votesPerUser: number | null;
      showLiveCounts: boolean;
      anonymize: boolean;
      requireReview: boolean;
      minAccountAgeDays: number;
    };
    fields: EventField[];
    cover: EventImage | null;
    coverSquare: EventImage | null;
    resultsPublished: boolean;
  };
  stages: EventStage[];
  currentStageId: string | null;
  nextStageId: string | null;
  overridden: boolean;
  phase: Phase;
  galleryOpen: boolean;
  viewer: {
    signedIn: boolean;
    submissions: OwnSubmission[];
    votesUsed: number;
    votesRemaining: number | null;
  };
};

export type GalleryItem = {
  id: string;
  data: EntryData;
  images: EventImage[];
  author: User | null;
  votes: number | null;
  voted: boolean;
  own: boolean;
};
type GalleryPage = { page: number; pageSize: number; total: number; submissions: GalleryItem[] };

export type EventResult = GalleryItem & { place: number; note: string | null };
export type VoteSummary = { votesUsed: number; votesRemaining: number | null };

export const eventAssetUrl = (slug: string, id: string): string => MediaUrl.eventAsset(slug, id);
export const eventImageUrl = (slug: string, id: string): string => MediaUrl.eventImage(slug, id);

/** `EventsApi` with its results typed. */
export const eventsApi = {
  list: (signal: AbortSignal): Promise<{ now: string; events: EventSummary[] }> => EventsApi.list(signal),
  detail: (slug: string, signal: AbortSignal): Promise<EventDetail> => EventsApi.detail(slug, signal),
  gallery: (slug: string, page: number, signal: AbortSignal): Promise<GalleryPage> =>
    EventsApi.gallery(slug, page, signal),
  results: (slug: string, signal: AbortSignal): Promise<{ publishedAt: string; results: EventResult[] }> =>
    EventsApi.results(slug, signal),
  submit: (slug: string, data: EntryData): Promise<OwnSubmission> => EventsApi.submit(slug, data),
  update: (slug: string, id: string, data: EntryData): Promise<OwnSubmission> => EventsApi.update(slug, id, data),
  withdraw: (slug: string, id: string): Promise<void> => EventsApi.withdraw(slug, id),
  uploadImage: (slug: string, file: File, signal: AbortSignal): Promise<EventImage> =>
    EventsApi.uploadImage(slug, file, file.name, signal),
  discardImage: (slug: string, id: string): Promise<void> => EventsApi.discardImage(slug, id),
  vote: (slug: string, submissionId: string): Promise<VoteSummary> => EventsApi.vote(slug, submissionId),
  unvote: (slug: string, submissionId: string): Promise<VoteSummary> => EventsApi.unvote(slug, submissionId),
};

const messages = new Map([
  ["event_not_found", "This event does not exist."],
  ["event_closed", "This event is archived and no longer accepts changes."],
  ["gallery_not_open", "Entries are not public yet."],
  ["submissions_closed", "Submissions are not open right now."],
  ["voting_closed", "Voting is not open right now."],
  ["submission_limit_reached", "You have reached the entry limit for this event."],
  ["submission_locked", "Entries can no longer be withdrawn."],
  ["submission_not_found", "This entry no longer exists."],
  ["submission_withdrawn", "This entry was withdrawn and cannot be edited."],
  ["invalid_event_submission", "Check the highlighted answers and try again."],
  ["invalid_event_image", "One of the images is no longer available. Add it again."],
  ["event_image_limit", "You have too many unsent images. Remove some and try again."],
  ["own_submission", "You cannot vote for your own entry."],
  ["vote_limit_reached", "You have used all your votes. Take one back to vote again."],
  ["account_too_new", "Your account is too new to take part in this event yet."],
  ["results_not_published", "Results are not published yet."],
  ["invalid_post_image", "Choose a JPEG, PNG or WebP image."],
  ["post_image_rejected", "This image did not pass the safety check."],
]);

export function eventErrorMessage(error: unknown) {
  if (error instanceof ApiError) {
    const message = messages.get(error.message);
    if (message) return message;
  }
  return errorMessage(error);
}
