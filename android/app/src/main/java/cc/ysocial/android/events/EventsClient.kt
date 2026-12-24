package cc.ysocial.android.events

import cc.ysocial.shared.api.EventsApi
import cc.ysocial.shared.contract.EventDetail as SharedEventDetail
import cc.ysocial.shared.contract.EventField as SharedEventField
import cc.ysocial.shared.contract.EventFieldType
import cc.ysocial.shared.contract.EventImage
import cc.ysocial.shared.contract.EventPhase
import cc.ysocial.shared.contract.EventResult
import cc.ysocial.shared.contract.EventStage as SharedEventStage
import cc.ysocial.shared.contract.EventStageKind
import cc.ysocial.shared.contract.EventSubmissionStatus
import cc.ysocial.shared.contract.EventSummary as SharedEventSummary
import cc.ysocial.shared.contract.GalleryItem as SharedGalleryItem
import cc.ysocial.shared.contract.OwnSubmission as SharedOwnSubmission
import cc.ysocial.shared.contract.User
import cc.ysocial.shared.contract.VoteSummary
import cc.ysocial.shared.network.MediaUrl
import java.time.Instant
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

typealias StageKind = EventStageKind

typealias FieldType = EventFieldType

typealias SubmissionStatus = EventSubmissionStatus

data class EventSummary(
    val slug: String,
    val title: String,
    val tagline: String,
    val cover: EventImage?,
    val phase: EventPhase,
    val stageKind: StageKind?,
    val stageTitle: String?,
    val startsAt: Instant?,
    val endsAt: Instant?,
)

data class EventStage(
    val id: String,
    val kind: StageKind,
    val title: String,
    val blurb: String,
    val startsAt: Instant,
    val endsAt: Instant,
)

data class EventField(
    val key: String,
    val label: String,
    val type: FieldType,
    val required: Boolean,
    val help: String?,
    val maxLength: Int?,
    val choices: List<String>,
)

sealed interface EntryValue {
    data class Text(val value: String) : EntryValue
    data class Flag(val value: Boolean) : EntryValue
}

data class OwnSubmission(
    val id: String,
    val status: SubmissionStatus,
    val data: Map<String, EntryValue>,
    val feedback: String?,
    val images: List<EventImage>,
)

data class EventAuthor(val handle: String, val displayName: String, val avatarUrl: String?)

data class GalleryItem(
    val id: String,
    val data: Map<String, EntryValue>,
    val images: List<EventImage>,
    val author: EventAuthor?,
    val votes: Int?,
    val voted: Boolean,
    val own: Boolean,
    val place: Int? = null,
    val note: String? = null,
)

data class EventDetail(
    val now: Instant,
    val id: String,
    val slug: String,
    val title: String,
    val tagline: String,
    val description: String,
    val rules: String,
    val reward: String,
    val open: Boolean,
    val maxSubmissions: Int,
    val fields: List<EventField>,
    val cover: EventImage?,
    val resultsPublished: Boolean,
    val stages: List<EventStage>,
    val currentStageId: String?,
    val nextStageId: String?,
    val overridden: Boolean,
    val phase: EventPhase,
    val galleryOpen: Boolean,
    val signedIn: Boolean,
    val submissions: List<OwnSubmission>,
    val votesRemaining: Int?,
) {
    val stage: EventStage? get() = stages.firstOrNull { it.id == currentStageId }
    val next: EventStage? get() = stages.firstOrNull { it.id == nextStageId }
}

data class GalleryPage(val page: Int, val total: Int, val items: List<GalleryItem>)

/** The shared [EventsApi] in the shape the event screens show: parsed times and typed entry values. */
class EventsClient(private val api: EventsApi, private val baseUrl: String) {

    suspend fun list(): List<EventSummary> = api.list().events.map { it.toView() }

    suspend fun detail(slug: String): EventDetail = api.detail(slug).toView()

    suspend fun gallery(slug: String, page: Int): GalleryPage =
        api.gallery(slug, page).let { result -> GalleryPage(result.page, result.total, result.submissions.map { it.toView() }) }

    suspend fun results(slug: String): List<GalleryItem> = api.results(slug).results.map { it.toView() }

    suspend fun submit(slug: String, data: Map<String, EntryValue>): OwnSubmission = api.submit(slug, data.toJson()).toView()

    suspend fun update(slug: String, id: String, data: Map<String, EntryValue>): OwnSubmission =
        api.update(slug, id, data.toJson()).toView()

    suspend fun withdraw(slug: String, id: String) = api.withdraw(slug, id)

    suspend fun uploadImage(slug: String, bytes: ByteArray, fileName: String?): EventImage = api.uploadImage(slug, bytes, fileName)

    suspend fun discardImage(slug: String, id: String) = api.discardImage(slug, id)

    suspend fun vote(slug: String, submissionId: String, on: Boolean): VoteSummary =
        if (on) api.vote(slug, submissionId) else api.unvote(slug, submissionId)

    fun assetUrl(slug: String, id: String) = MediaUrl.eventAsset(baseUrl, slug, id)

    fun imageUrl(slug: String, id: String) = MediaUrl.eventImage(baseUrl, slug, id)
}

private fun instant(value: String?): Instant? = value?.let { runCatching { Instant.parse(it) }.getOrNull() }

private fun Map<String, EntryValue>.toJson(): Map<String, JsonPrimitive> = mapValues { (_, value) ->
    when (value) {
        is EntryValue.Text -> JsonPrimitive(value.value)
        is EntryValue.Flag -> JsonPrimitive(value.value)
    }
}

private fun Map<String, JsonPrimitive>.toEntryData(): Map<String, EntryValue> = mapNotNull { (key, value) ->
    val entry = if (value.isString) EntryValue.Text(value.content) else value.booleanOrNull?.let { EntryValue.Flag(it) }
    entry?.let { key to it }
}.toMap()

private fun SharedEventSummary.toView() = EventSummary(
    slug = slug,
    title = title,
    tagline = tagline,
    cover = cover,
    phase = phase,
    stageKind = stage?.kind,
    stageTitle = stage?.title,
    startsAt = instant(startsAt),
    endsAt = instant(endsAt),
)

private fun SharedEventStage.toView() = EventStage(
    id = id,
    kind = kind,
    title = title,
    blurb = blurb,
    startsAt = instant(startsAt) ?: Instant.EPOCH,
    endsAt = instant(endsAt) ?: Instant.EPOCH,
)

private fun SharedEventField.toView() = EventField(key, label, type, required, help, maxLength, choices.orEmpty())

private fun SharedOwnSubmission.toView() = OwnSubmission(id, status, data.toEntryData(), feedback, images)

private fun User.toView() = EventAuthor(handle, displayName, avatarUrl)

private fun SharedGalleryItem.toView() = GalleryItem(
    id = id,
    data = data.toEntryData(),
    images = images,
    author = author?.toView(),
    votes = votes,
    voted = voted,
    own = own,
)

private fun EventResult.toView() = GalleryItem(
    id = id,
    data = data.toEntryData(),
    images = images,
    author = author?.toView(),
    votes = votes,
    voted = voted,
    own = own,
    place = place,
    note = note,
)

private fun SharedEventDetail.toView() = EventDetail(
    now = instant(now) ?: Instant.now(),
    id = event.id,
    slug = event.slug,
    title = event.title,
    tagline = event.tagline,
    description = event.description,
    rules = event.rules,
    reward = event.reward,
    open = event.visibility == "published",
    maxSubmissions = event.settings.maxSubmissionsPerUser,
    fields = event.fields.map { it.toView() },
    cover = event.cover,
    resultsPublished = event.resultsPublished,
    stages = stages.map { it.toView() },
    currentStageId = currentStageId,
    nextStageId = nextStageId,
    overridden = overridden,
    phase = phase,
    galleryOpen = galleryOpen,
    signedIn = viewer.signedIn,
    submissions = viewer.submissions.map { it.toView() },
    votesRemaining = viewer.votesRemaining,
)
