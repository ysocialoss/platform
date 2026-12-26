package cc.ysocial.shared.contract

import cc.ysocial.shared.contract.serialization.LenientListSerializer
import cc.ysocial.shared.contract.serialization.OrElseSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive

/** Where an event is as a whole. */
@Serializable
enum class EventPhase {
    @SerialName("upcoming") Upcoming,
    @SerialName("live") Live,
    @SerialName("judging") Judging,
    @SerialName("ended") Ended,
}

/** What can be done during a stage. */
@Serializable
enum class EventStageKind {
    @SerialName("info") Info,

    /** Entries can be sent, edited and withdrawn. */
    @SerialName("submission") Submission,

    /** Entries are frozen while moderators look at them. */
    @SerialName("review") Review,
    @SerialName("voting") Voting,
    @SerialName("results") Results,
}

/** How a field of the entry form is filled in. */
@Serializable
enum class EventFieldType {
    @SerialName("text") Text,
    @SerialName("longtext") LongText,
    @SerialName("url") Url,

    /** The value is the id of an uploaded image. */
    @SerialName("image") Image,

    /** One of [EventField.choices]. */
    @SerialName("select") Select,

    /** The value is a boolean. */
    @SerialName("checkbox") Checkbox,
}

@Serializable
enum class EventSubmissionStatus {
    @SerialName("pending") Pending,
    @SerialName("approved") Approved,
    @SerialName("rejected") Rejected,
    @SerialName("withdrawn") Withdrawn,
}

/** An image of an event or entry; load it with `MediaUrl.eventAsset` or `MediaUrl.eventImage`. */
@Serializable
data class EventImage(val id: String, val width: Int = 1, val height: Int = 1, val blurhash: String? = null)

/** The stage an event in the list is in. */
@Serializable
data class EventStageSummary(
    @Serializable(with = StageKindSerializer::class)
    val kind: EventStageKind,
    val title: String = "",
    val endsAt: String? = null,
)

/** An event in the list. Times are ISO 8601. */
@Serializable
data class EventSummary(
    val slug: String,
    val title: String = "",
    val tagline: String = "",
    val cover: EventImage? = null,
    val coverSquare: EventImage? = null,
    @Serializable(with = PhaseSerializer::class)
    val phase: EventPhase,
    val stage: EventStageSummary? = null,
    val startsAt: String? = null,
    val endsAt: String? = null,
)

/** Response of `GET /api/events`. [now] is the server's clock, which stages change by. */
@Serializable
data class EventList(
    val now: String,
    @Serializable(with = EventSummaryListSerializer::class)
    val events: List<EventSummary> = emptyList(),
)

// Kinds this client doesn't know yet are shown as the plainest one.
internal object PhaseSerializer : OrElseSerializer<EventPhase>(EventPhase.serializer(), EventPhase.Ended)

internal object StageKindSerializer : OrElseSerializer<EventStageKind>(EventStageKind.serializer(), EventStageKind.Info)

internal object FieldTypeSerializer : OrElseSerializer<EventFieldType>(EventFieldType.serializer(), EventFieldType.Text)

internal object SubmissionStatusSerializer :
    OrElseSerializer<EventSubmissionStatus>(EventSubmissionStatus.serializer(), EventSubmissionStatus.Pending)

internal object EventSummaryListSerializer : LenientListSerializer<EventSummary>(EventSummary.serializer())

/** Part of an event's schedule. Times are ISO 8601. */
@Serializable
data class EventStage(
    val id: String,
    @Serializable(with = StageKindSerializer::class)
    val kind: EventStageKind,
    val title: String = "",
    val blurb: String = "",
    val startsAt: String,
    val endsAt: String,
)

/** A field of the entry form. */
@Serializable
data class EventField(
    val key: String,
    val label: String = "",
    @Serializable(with = FieldTypeSerializer::class)
    val type: EventFieldType,
    val required: Boolean = false,
    val help: String? = null,
    val maxLength: Int? = null,
    val choices: List<String>? = null,
)

/** The rules the server applies to entries and votes. */
@Serializable
data class EventSettings(
    val maxSubmissionsPerUser: Int = 1,
    /** Null for as many as there are entries. */
    val votesPerUser: Int? = null,
    val showLiveCounts: Boolean = false,
    /** Entries are shown without their authors. */
    val anonymize: Boolean = false,
    val requireReview: Boolean = false,
    val minAccountAgeDays: Int = 0,
)

/** What an event is about. Texts are Markdown. */
@Serializable
data class EventInfo(
    val id: String,
    val slug: String,
    val title: String = "",
    val tagline: String = "",
    val description: String = "",
    val rules: String = "",
    val reward: String = "",
    /** `published`, or `archived` once nothing can change anymore. */
    val visibility: String = "published",
    val settings: EventSettings = EventSettings(),
    val fields: List<EventField> = emptyList(),
    val cover: EventImage? = null,
    val coverSquare: EventImage? = null,
    val resultsPublished: Boolean = false,
)

/**
 * One of the viewer's own entries. [data] is by [EventField.key]: a string, or a boolean for a
 * checkbox. [feedback] says why it was rejected.
 */
@Serializable
data class OwnSubmission(
    val id: String,
    @Serializable(with = SubmissionStatusSerializer::class)
    val status: EventSubmissionStatus,
    val data: Map<String, JsonPrimitive> = emptyMap(),
    val feedback: String? = null,
    val createdAt: String,
    val updatedAt: String,
    val images: List<EventImage> = emptyList(),
)

/** What the viewer has done in an event. [votesRemaining] is null without a limit. */
@Serializable
data class EventViewer(
    val signedIn: Boolean = false,
    val submissions: List<OwnSubmission> = emptyList(),
    val votesUsed: Int = 0,
    val votesRemaining: Int? = null,
)

/** Response of `GET /api/events/:slug`. */
@Serializable
data class EventDetail(
    /** The server's clock, ISO 8601. */
    val now: String,
    val event: EventInfo,
    val stages: List<EventStage> = emptyList(),
    val currentStageId: String? = null,
    val nextStageId: String? = null,
    /** The current stage was picked by hand instead of by the schedule. */
    val overridden: Boolean = false,
    @Serializable(with = PhaseSerializer::class)
    val phase: EventPhase,
    val galleryOpen: Boolean = false,
    val viewer: EventViewer = EventViewer(),
) {
    val currentStage: EventStage? get() = stages.firstOrNull { it.id == currentStageId }
    val nextStage: EventStage? get() = stages.firstOrNull { it.id == nextStageId }
}

/** An approved entry. [author] and [votes] are null while they are kept secret. */
@Serializable
data class GalleryItem(
    val id: String,
    val data: Map<String, JsonPrimitive> = emptyMap(),
    val images: List<EventImage> = emptyList(),
    val author: User? = null,
    val votes: Int? = null,
    val voted: Boolean = false,
    val own: Boolean = false,
)

/** Response of `GET /api/events/:slug/submissions`. Pages count from 1. */
@Serializable
data class GalleryPage(
    val page: Int = 1,
    val pageSize: Int = 0,
    val total: Int = 0,
    val submissions: List<GalleryItem> = emptyList(),
)

/** A winning entry: [GalleryItem] with its [place] and what the jury says about it. */
@Serializable
data class EventResult(
    val id: String,
    val data: Map<String, JsonPrimitive> = emptyMap(),
    val images: List<EventImage> = emptyList(),
    val author: User? = null,
    val votes: Int? = null,
    val voted: Boolean = false,
    val own: Boolean = false,
    val place: Int,
    val note: String? = null,
)

/** Response of `GET /api/events/:slug/results`, best place first. */
@Serializable
data class EventResults(val publishedAt: String, val results: List<EventResult> = emptyList())

/** The viewer's votes after voting. [votesRemaining] is null without a limit. */
@Serializable
data class VoteSummary(val votesUsed: Int = 0, val votesRemaining: Int? = null)
