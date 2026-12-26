package cc.ysocial.shared.api.admin

import cc.ysocial.shared.contract.AdminEventDetail
import cc.ysocial.shared.contract.AdminEventList
import cc.ysocial.shared.contract.AdminSubmissionPage
import cc.ysocial.shared.contract.EventField
import cc.ysocial.shared.contract.EventImage
import cc.ysocial.shared.contract.EventRanking
import cc.ysocial.shared.contract.EventReview
import cc.ysocial.shared.contract.EventSchedule
import cc.ysocial.shared.contract.EventSettings
import cc.ysocial.shared.contract.EventStageInput
import cc.ysocial.shared.contract.EventVisibility
import cc.ysocial.shared.contract.PublishedWinners
import cc.ysocial.shared.contract.WinnersInput
import cc.ysocial.shared.network.decode
import io.ktor.client.HttpClient
import io.ktor.client.request.delete
import io.ktor.client.request.parameter
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.put
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Sets events up, for staff. Moderators may read and review entries; the rest is for admins. An unknown
 * event is `ApiError(404, "event_not_found")`. Images load from `MediaUrl.adminEventAsset` and
 * `MediaUrl.adminEventImage`.
 */
class AdminEventsApi(private val client: HttpClient) {

    /** `GET /api/admin/features/events`: every event, drafts too. */
    suspend fun list(): AdminEventList = client.load("features/events").decode()

    /** `GET /api/admin/features/events/:id` */
    suspend fun detail(id: String): AdminEventDetail = client.load("features/events/${id.segment}").decode()

    /** `POST /api/admin/features/events`: starts a draft. Fails with `ApiError(409, "event_slug_taken")`. */
    suspend fun create(slug: String, title: String): AdminEventDetail =
        client.post(EVENTS) { json(CreateRequest(slug, title)) }.decode()

    /** `PATCH /api/admin/features/events/:id`. Fails with `event_needs_stages` or `event_fields_locked`. */
    suspend fun update(id: String, changes: EventChanges): AdminEventDetail =
        client.patch(path(id)) { json(changes.body()) }.decode()

    /** `DELETE /api/admin/features/events/:id`. Fails with `event_not_deletable` unless it's a draft without entries. */
    suspend fun remove(id: String) {
        client.delete(path(id))
    }

    /** `GET /api/admin/features/events/:id/stages` */
    suspend fun stages(id: String): EventSchedule = client.load("features/events/${id.segment}/stages").decode()

    /** `PUT /api/admin/features/events/:id/stages`: replaces the schedule. Fails with `invalid_event_stages`. */
    suspend fun saveStages(id: String, stages: List<EventStageInput>): AdminEventDetail =
        client.put("${path(id)}/stages") { json(StagesRequest(stages)) }.decode()

    /** `PUT /api/admin/features/events/:id/override`: holds the event in a stage; null follows the schedule again. */
    suspend fun setStageOverride(id: String, stageId: String?): AdminEventDetail =
        client.put("${path(id)}/override") {
            // Built by hand: the client's own Json leaves nulls out, and here null means something.
            json(buildJsonObject { put("stageId", stageId) })
        }.decode()

    /** `POST /api/admin/features/events/:id/assets`: uploads a JPEG, PNG or WebP for the cover or the texts. */
    suspend fun uploadImage(id: String, image: ByteArray, fileName: String? = null): EventImage =
        client.post("${path(id)}/assets") { imageUpload(image, fileName) }.decode()

    /**
     * `GET /api/admin/features/events/:id/submissions`. [status] is `pending`, `approved`, `rejected`,
     * `withdrawn` or null for all. [page] counts from 1.
     */
    suspend fun submissions(id: String, status: String? = null, page: Int = 1): AdminSubmissionPage =
        client.load("features/events/${id.segment}/submissions") {
            parameter("page", page)
            parameter("status", status)
        }.decode()

    /** `PATCH /api/admin/features/events/:id/submissions/:submissionId`. Fails with `feedback_required` or `submission_withdrawn`. */
    suspend fun review(id: String, submissionId: String, review: EventReview) {
        client.patch("${path(id)}/submissions/${submissionId.segment}") { json(review) }
    }

    /** `GET /api/admin/features/events/:id/winners`: approved entries, most votes first. */
    suspend fun ranking(id: String): EventRanking = client.load("features/events/${id.segment}/winners").decode()

    /** `POST /api/admin/features/events/:id/winners`: publishes the results. Fails with `invalid_results`. */
    suspend fun publishWinners(id: String, winners: WinnersInput): PublishedWinners =
        client.post("${path(id)}/winners") { json(winners) }.decode()

    /** `DELETE /api/admin/features/events/:id/winners`: takes the results back. */
    suspend fun unpublishWinners(id: String) {
        client.delete("${path(id)}/winners")
    }

    private fun path(id: String) = "$EVENTS/${id.segment}"

    /** Fields left null stay as they are. */
    data class EventChanges(
        val title: String? = null,
        val tagline: String? = null,
        val description: String? = null,
        val rules: String? = null,
        val reward: String? = null,
        val visibility: EventVisibility? = null,
        val settings: EventSettings? = null,
        val fields: List<EventField>? = null,
        val cover: Cover? = null,
        val coverSquare: Cover? = null,
    ) {
        /** An uploaded image, or no cover at all when [assetId] is null. */
        data class Cover(val assetId: String?)

        internal fun body(): JsonObject = buildJsonObject {
            title?.let { put("title", it) }
            tagline?.let { put("tagline", it) }
            description?.let { put("description", it) }
            rules?.let { put("rules", it) }
            reward?.let { put("reward", it) }
            visibility?.let { put("visibility", complete.encodeToJsonElement(EventVisibility.serializer(), it)) }
            settings?.let { put("settings", complete.encodeToJsonElement(EventSettings.serializer(), it)) }
            this@EventChanges.fields?.let { put("fields", withoutNulls.encodeToJsonElement(ListSerializer(EventField.serializer()), it)) }
            cover?.let { put("coverAssetId", it.assetId) }
            coverSquare?.let { put("coverSquareAssetId", it.assetId) }
        }
    }

    @Serializable
    private data class CreateRequest(val slug: String, val title: String)

    @Serializable
    private data class StagesRequest(val stages: List<EventStageInput>)

    private companion object {
        const val EVENTS = "api/admin/features/events"

        // The server wants every setting, null for no vote limit included, but no nulls in a field.
        val complete = Json { encodeDefaults = true }
        val withoutNulls = Json { encodeDefaults = true; explicitNulls = false }
    }
}
