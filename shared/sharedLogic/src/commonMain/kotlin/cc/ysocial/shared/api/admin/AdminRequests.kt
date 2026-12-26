package cc.ysocial.shared.api.admin

import io.ktor.client.HttpClient
import io.ktor.client.plugins.retry
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.http.ContentType
import io.ktor.http.content.ByteArrayContent
import io.ktor.http.contentType
import io.ktor.http.encodeURLParameter
import io.ktor.http.encodeURLPathPart

/*
 * The staff API, `/api/admin`. It only takes the cookie session of an admin or moderator, sent from the
 * dashboard's own origin: 401 is signed out, `ApiError(403, "staff_required")` no staff, and
 * `ApiError(403, "admin_required")` something only admins may do.
 */

/** Not retried: the dashboard says what's wrong right away, and most of its pages poll anyway. */
internal suspend fun HttpClient.load(path: String, configure: HttpRequestBuilder.() -> Unit = {}): HttpResponse =
    get("api/admin/$path") {
        retry { noRetry() }
        configure()
    }

internal inline fun <reified T> HttpRequestBuilder.json(body: T) {
    contentType(ContentType.Application.Json)
    setBody(body)
}

/** An image as the API takes it: raw bytes, with the name in a header. */
internal fun HttpRequestBuilder.imageUpload(image: ByteArray, fileName: String?) {
    setBody(ByteArrayContent(image, ContentType.Application.OctetStream))
    fileName?.let { header("X-Post-Image-Name", it.take(MAX_FILE_NAME).encodeURLParameter()) }
}

internal val String.segment: String get() = encodeURLPathPart()

private const val MAX_FILE_NAME = 255
