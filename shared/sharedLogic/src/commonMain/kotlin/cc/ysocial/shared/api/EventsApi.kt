package cc.ysocial.shared.api

import cc.ysocial.shared.contract.EventDetail
import cc.ysocial.shared.contract.EventImage
import cc.ysocial.shared.contract.EventList
import cc.ysocial.shared.contract.EventResults
import cc.ysocial.shared.contract.GalleryPage
import cc.ysocial.shared.contract.OwnSubmission
import cc.ysocial.shared.contract.VoteSummary
import cc.ysocial.shared.network.decode
import io.ktor.client.HttpClient
import io.ktor.client.plugins.timeout
import io.ktor.client.request.HttpRequestBuilder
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
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive

/**
 * Community events: contests people enter and vote on. Reading works signed out; entering and
 * voting needs an approved account and the right stage. An unknown event is
 * `ApiError(404, "event_not_found")`, an archived one `ApiError(409, "event_closed")`.
 */
class EventsApi(private val client: HttpClient) {

    /** `GET /api/events` */
    suspend fun list(): EventList = client.get("api/events").decode()

    /** `GET /api/events/:slug`: the event, its schedule, and what the viewer has done in it. */
    suspend fun detail(slug: String): EventDetail = client.get(path(slug)).decode()

    /** `GET /api/events/:slug/submissions`: approved entries, [page] from 1. Fails with `gallery_not_open`. */
    suspend fun gallery(slug: String, page: Int = 1): GalleryPage =
        client.get("${path(slug)}/submissions") { parameter("page", page) }.decode()

    /** `GET /api/events/:slug/results`. Fails with `results_not_published`. */
    suspend fun results(slug: String): EventResults = client.get("${path(slug)}/results").decode()

    /**
     * `POST /api/events/:slug/my-submissions`: enters the event. [data] is by field key: a string,
     * or a boolean for a checkbox. Fails with `submissions_closed`, `submission_limit_reached`,
     * `invalid_event_submission` or `account_too_new`.
     */
    suspend fun submit(slug: String, data: Map<String, JsonPrimitive>): OwnSubmission =
        client.post("${path(slug)}/my-submissions") { entry(data) }.decode()

    /** `PUT /api/events/:slug/my-submissions/:id`: replaces an entry's [data]. Fails like [submit]. */
    suspend fun update(slug: String, id: String, data: Map<String, JsonPrimitive>): OwnSubmission =
        client.put("${path(slug)}/my-submissions/${id.encodeURLPathPart()}") { entry(data) }.decode()

    /** `DELETE /api/events/:slug/my-submissions/:id`. Fails with `submission_locked` once entries are frozen. */
    suspend fun withdraw(slug: String, id: String) {
        client.delete("${path(slug)}/my-submissions/${id.encodeURLPathPart()}") { short() }
    }

    /**
     * `POST /api/events/:slug/submission-images`: uploads a JPEG, PNG or WebP for an image field,
     * whose value is then the returned id.
     */
    suspend fun uploadImage(slug: String, image: ByteArray, fileName: String? = null): EventImage =
        client.post("${path(slug)}/submission-images") {
            setBody(ByteArrayContent(image, ContentType.Application.OctetStream))
            fileName?.let { header("X-Post-Image-Name", it.take(MAX_FILE_NAME).encodeURLParameter()) }
            timeout { requestTimeoutMillis = 45_000 }
        }.decode()

    /** `DELETE /api/events/:slug/submission-images/:id`: drops an uploaded image that won't be sent. */
    suspend fun discardImage(slug: String, id: String) {
        client.delete("${path(slug)}/submission-images/${id.encodeURLPathPart()}") { short() }
    }

    /** `PUT /api/events/:slug/votes/:submissionId`. Fails with `voting_closed`, `own_submission` or `vote_limit_reached`. */
    suspend fun vote(slug: String, submissionId: String): VoteSummary =
        client.put(votePath(slug, submissionId)) { short() }.decode()

    /** `DELETE /api/events/:slug/votes/:submissionId`: takes a vote back. */
    suspend fun unvote(slug: String, submissionId: String): VoteSummary =
        client.delete(votePath(slug, submissionId)) { short() }.decode()

    private fun path(slug: String) = "api/events/${slug.encodeURLPathPart()}"

    private fun votePath(slug: String, submissionId: String) = "${path(slug)}/votes/${submissionId.encodeURLPathPart()}"

    private fun HttpRequestBuilder.entry(data: Map<String, JsonPrimitive>) {
        contentType(ContentType.Application.Json)
        setBody(Entry(data))
        timeout { requestTimeoutMillis = 20_000 }
    }

    private fun HttpRequestBuilder.short() {
        timeout { requestTimeoutMillis = 10_000 }
    }

    @Serializable
    private data class Entry(val data: Map<String, JsonPrimitive>)

    private companion object {
        const val MAX_FILE_NAME = 255
    }
}
