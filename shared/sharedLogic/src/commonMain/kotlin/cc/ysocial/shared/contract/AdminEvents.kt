package cc.ysocial.shared.contract

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive

/** Who can see an event. Nothing changes anymore once it's archived. */
@Serializable
enum class EventVisibility {
    @SerialName("draft") Draft,
    @SerialName("published") Published,
    @SerialName("archived") Archived,
}

/** An event in the staff list. */
@Serializable
data class AdminEventSummary(
    val id: String,
    val slug: String,
    val title: String,
    val visibility: EventVisibility,
    val phase: EventPhase,
    val stageTitle: String? = null,
    val submissionCount: Int = 0,
    val pendingCount: Int = 0,
    val resultsPublished: Boolean = false,
)

/** Response of `GET /api/admin/features/events`. */
@Serializable
data class AdminEventList(val canEdit: Boolean = false, val events: List<AdminEventSummary> = emptyList())

/** Response of `GET /api/admin/features/events/:id` and of every change to an event. */
@Serializable
data class AdminEventDetail(
    /** The server's clock, ISO 8601. */
    val now: String,
    val canEdit: Boolean = false,
    val event: EventInfo,
    val stages: List<EventStage> = emptyList(),
    val currentStageId: String? = null,
    val nextStageId: String? = null,
    val overridden: Boolean = false,
    val phase: EventPhase,
    val submissionCount: Int = 0,
    val pendingCount: Int = 0,
)

/** Response of `GET /api/admin/features/events/:id/stages`. */
@Serializable
data class EventSchedule(
    val stages: List<EventStage> = emptyList(),
    val currentStageId: String? = null,
    val nextStageId: String? = null,
    val overridden: Boolean = false,
    val phase: EventPhase,
)

/** A stage to save. Without an [id] it's a new one. */
@Serializable
data class EventStageInput(
    val id: String? = null,
    val kind: EventStageKind,
    val title: String,
    val blurb: String,
    val startsAt: String,
    val endsAt: String,
)

/** Who sent an entry. */
@Serializable
data class EntryAuthor(
    val id: String,
    val handle: String,
    val displayName: String? = null,
    val avatarUrl: String? = null,
)

/** An entry as staff review it. */
@Serializable
data class AdminSubmission(
    val id: String,
    val status: EventSubmissionStatus,
    val data: Map<String, JsonPrimitive> = emptyMap(),
    /** Only for staff. */
    val reviewNote: String? = null,
    /** The author sees it. */
    val feedback: String? = null,
    val reviewedAt: String? = null,
    val createdAt: String,
    val updatedAt: String,
    val images: List<EventImage> = emptyList(),
    val author: EntryAuthor? = null,
    val votes: Int = 0,
)

/** Response of `GET /api/admin/features/events/:id/submissions`. */
@Serializable
data class AdminSubmissionPage(
    val page: Int = 1,
    val pageSize: Int = 0,
    val total: Int = 0,
    val submissions: List<AdminSubmission> = emptyList(),
)

/** What staff decided about an entry. Rejecting one needs [feedback]. */
@Serializable
data class EventReview(
    val status: EventSubmissionStatus,
    val reviewNote: String? = null,
    val feedback: String? = null,
)

/** An approved entry with its votes, and its [place] once results are out. */
@Serializable
data class RankedSubmission(
    val id: String,
    val data: Map<String, JsonPrimitive> = emptyMap(),
    val images: List<EventImage> = emptyList(),
    val author: EntryAuthor? = null,
    val votes: Int = 0,
    val place: Int? = null,
    val note: String? = null,
)

/** Response of `GET /api/admin/features/events/:id/winners`, most votes first. */
@Serializable
data class EventRanking(
    val canEdit: Boolean = false,
    val resultsPublishedAt: String? = null,
    val submissions: List<RankedSubmission> = emptyList(),
)

/** Gives an entry a place, with what the jury says about it. */
@Serializable
data class WinnerInput(val submissionId: String, val place: Int, val note: String? = null)

/** The winners to publish. Places up to [badgeMaxPlace] get a badge that says [badgeReason]. */
@Serializable
data class WinnersInput(
    val results: List<WinnerInput>,
    val badgeMaxPlace: Int? = null,
    val badgeReason: String? = null,
)

/** The published ranking. [skippedBadges] couldn't be given: the winner has too many. */
@Serializable
data class PublishedWinners(val skippedBadges: Int = 0, val submissions: List<RankedSubmission> = emptyList())
