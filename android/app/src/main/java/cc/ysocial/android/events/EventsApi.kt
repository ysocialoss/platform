package cc.ysocial.android.events

import cc.ysocial.shared.network.decode
import io.ktor.client.HttpClient
import io.ktor.client.plugins.timeout
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.content.ByteArrayContent
import io.ktor.http.contentType
import io.ktor.http.encodeURLParameter
import io.ktor.http.encodeURLPathPart
import java.time.Instant
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

enum class EventPhase { Upcoming, Live, Judging, Ended }

enum class StageKind { Info, Submission, Review, Voting, Results }

enum class FieldType { Text, LongText, Url, Image, Select, Checkbox }

enum class SubmissionStatus { Pending, Approved, Rejected, Withdrawn }

data class EventImage(val id: String, val width: Int, val height: Int, val blurhash: String?)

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

data class VoteSummary(val votesUsed: Int, val votesRemaining: Int?)

class EventsApi(private val client: HttpClient, private val baseUrl: String) {

    suspend fun list(): Pair<Instant, List<EventSummary>> {
        val body = client.get("api/events").decode<JsonObject>()
        return body.instant("now")!! to body.array("events").map { it.jsonObject.toSummary() }
    }

    suspend fun detail(slug: String): EventDetail = client.get(base(slug)).decode<JsonObject>().toDetail()

    suspend fun gallery(slug: String, page: Int): GalleryPage {
        val body = client.get("${base(slug)}/submissions") { parameter("page", page) }.decode<JsonObject>()
        return GalleryPage(body.int("page") ?: page, body.int("total") ?: 0, body.array("submissions").map { it.jsonObject.toGalleryItem() })
    }

    suspend fun results(slug: String): List<GalleryItem> =
        client.get("${base(slug)}/results").decode<JsonObject>().array("results").map { it.jsonObject.toGalleryItem() }

    suspend fun submit(slug: String, data: Map<String, EntryValue>): OwnSubmission =
        client.post("${base(slug)}/my-submissions") {
            contentType(ContentType.Application.Json)
            setBody(entryBody(data))
            timeout { requestTimeoutMillis = 20_000 }
        }.decode<JsonObject>().toOwnSubmission()

    suspend fun update(slug: String, id: String, data: Map<String, EntryValue>): OwnSubmission =
        client.put("${base(slug)}/my-submissions/${id.encodeURLPathPart()}") {
            contentType(ContentType.Application.Json)
            setBody(entryBody(data))
            timeout { requestTimeoutMillis = 20_000 }
        }.decode<JsonObject>().toOwnSubmission()

    suspend fun withdraw(slug: String, id: String) {
        client.delete("${base(slug)}/my-submissions/${id.encodeURLPathPart()}") { timeout { requestTimeoutMillis = 10_000 } }
    }

    suspend fun uploadImage(slug: String, bytes: ByteArray, fileName: String?): EventImage =
        client.post("${base(slug)}/submission-images") {
            setBody(ByteArrayContent(bytes, ContentType.Application.OctetStream))
            fileName?.let { header("X-Post-Image-Name", it.take(255).encodeURLParameter()) }
            timeout { requestTimeoutMillis = 45_000 }
        }.decode<JsonObject>().toImage()

    suspend fun discardImage(slug: String, id: String) {
        client.delete("${base(slug)}/submission-images/${id.encodeURLPathPart()}") { timeout { requestTimeoutMillis = 10_000 } }
    }

    suspend fun vote(slug: String, submissionId: String, on: Boolean): VoteSummary {
        val path = "${base(slug)}/votes/${submissionId.encodeURLPathPart()}"
        val response = if (on) {
            client.put(path) { timeout { requestTimeoutMillis = 10_000 } }
        } else {
            client.delete(path) { timeout { requestTimeoutMillis = 10_000 } }
        }
        val body = response.decode<JsonObject>()
        return VoteSummary(body.int("votesUsed") ?: 0, body.int("votesRemaining"))
    }

    fun assetUrl(slug: String, id: String) = "${baseUrl.trimEnd('/')}/${base(slug)}/assets/${id.encodeURLPathPart()}"

    fun imageUrl(slug: String, id: String) = "${baseUrl.trimEnd('/')}/${base(slug)}/images/${id.encodeURLPathPart()}"

    private fun base(slug: String) = "api/events/${slug.encodeURLPathPart()}"

    private fun entryBody(data: Map<String, EntryValue>) = buildJsonObject {
        put(
            "data",
            buildJsonObject {
                data.forEach { (key, value) ->
                    when (value) {
                        is EntryValue.Text -> put(key, value.value)
                        is EntryValue.Flag -> put(key, value.value)
                    }
                }
            },
        )
    }
}

private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull

private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull

private fun JsonObject.bool(key: String): Boolean = (this[key] as? JsonPrimitive)?.booleanOrNull == true

private fun JsonObject.instant(key: String): Instant? = string(key)?.let { runCatching { Instant.parse(it) }.getOrNull() }

private fun JsonObject.array(key: String): JsonArray = (this[key] as? JsonArray) ?: JsonArray(emptyList())

private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

private inline fun <reified T : Enum<T>> String?.toEnum(): T? =
    this?.let { name -> enumValues<T>().firstOrNull { it.name.equals(name, ignoreCase = true) } }

private fun JsonObject.toImage() = EventImage(string("id")!!, int("width") ?: 1, int("height") ?: 1, string("blurhash"))

private fun JsonObject.toSummary(): EventSummary {
    val stage = obj("stage")
    return EventSummary(
        slug = string("slug")!!,
        title = string("title").orEmpty(),
        tagline = string("tagline").orEmpty(),
        cover = obj("cover")?.toImage(),
        phase = string("phase").toEnum<EventPhase>() ?: EventPhase.Ended,
        stageKind = stage?.string("kind").toEnum<StageKind>(),
        stageTitle = stage?.string("title"),
        startsAt = instant("startsAt"),
        endsAt = instant("endsAt"),
    )
}

private fun JsonObject.toStage() = EventStage(
    id = string("id")!!,
    kind = string("kind").toEnum<StageKind>() ?: StageKind.Info,
    title = string("title").orEmpty(),
    blurb = string("blurb").orEmpty(),
    startsAt = instant("startsAt") ?: Instant.EPOCH,
    endsAt = instant("endsAt") ?: Instant.EPOCH,
)

private fun JsonObject.toField() = EventField(
    key = string("key")!!,
    label = string("label").orEmpty(),
    type = string("type")?.replace("longtext", "LongText").toEnum<FieldType>() ?: FieldType.Text,
    required = bool("required"),
    help = string("help"),
    maxLength = int("maxLength"),
    choices = array("choices").mapNotNull { (it as? JsonPrimitive)?.contentOrNull },
)

private fun JsonObject.toEntryData(): Map<String, EntryValue> = obj("data").orEmpty().mapNotNull { (key, value) ->
    val primitive = value as? JsonPrimitive ?: return@mapNotNull null
    val entry = if (primitive.isString) EntryValue.Text(primitive.content) else primitive.booleanOrNull?.let { EntryValue.Flag(it) }
    entry?.let { key to it }
}.toMap()

private fun JsonObject.toOwnSubmission() = OwnSubmission(
    id = string("id")!!,
    status = string("status").toEnum<SubmissionStatus>() ?: SubmissionStatus.Pending,
    data = toEntryData(),
    feedback = string("feedback"),
    images = array("images").map { it.jsonObject.toImage() },
)

private fun JsonObject.toGalleryItem(): GalleryItem {
    val author = obj("author")
    return GalleryItem(
        id = string("id")!!,
        data = toEntryData(),
        images = array("images").map { it.jsonObject.toImage() },
        author = author?.let { EventAuthor(it.string("handle").orEmpty(), it.string("displayName").orEmpty(), it.string("avatarUrl")) },
        votes = int("votes"),
        voted = bool("voted"),
        own = bool("own"),
        place = int("place"),
        note = string("note"),
    )
}

private fun JsonObject.toDetail(): EventDetail {
    val event = obj("event")!!
    val settings = event.obj("settings")
    val viewer = obj("viewer")
    return EventDetail(
        now = instant("now") ?: Instant.now(),
        id = event.string("id")!!,
        slug = event.string("slug")!!,
        title = event.string("title").orEmpty(),
        tagline = event.string("tagline").orEmpty(),
        description = event.string("description").orEmpty(),
        rules = event.string("rules").orEmpty(),
        reward = event.string("reward").orEmpty(),
        open = event.string("visibility") == "published",
        maxSubmissions = settings?.int("maxSubmissionsPerUser") ?: 1,
        fields = event.array("fields").map { it.jsonObject.toField() },
        cover = event.obj("cover")?.toImage(),
        resultsPublished = event.bool("resultsPublished"),
        stages = array("stages").map { it.jsonObject.toStage() },
        currentStageId = string("currentStageId"),
        nextStageId = string("nextStageId"),
        overridden = bool("overridden"),
        phase = string("phase").toEnum<EventPhase>() ?: EventPhase.Ended,
        galleryOpen = bool("galleryOpen"),
        signedIn = viewer?.bool("signedIn") == true,
        submissions = viewer?.array("submissions").orEmpty().map { it.jsonObject.toOwnSubmission() },
        votesRemaining = viewer?.int("votesRemaining"),
    )
}
