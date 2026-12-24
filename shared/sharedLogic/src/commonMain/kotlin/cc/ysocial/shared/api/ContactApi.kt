package cc.ysocial.shared.api

import io.ktor.client.HttpClient
import io.ktor.client.plugins.timeout
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.serialization.Serializable

/**
 * A message to the people running the server. [name] and [email] are optional; without an address
 * nobody can answer. [website] is a trap for bots: a field people don't see and leave empty.
 */
@Serializable
data class ContactInput(
    val message: String,
    val name: String? = null,
    val email: String? = null,
    val website: String? = null,
) {
    /** Whether [message] has a length the server takes. */
    val isComplete: Boolean get() = message.trim().length in MESSAGE_MIN..MESSAGE_MAX

    companion object {
        const val MESSAGE_MIN = 10
        const val MESSAGE_MAX = 2000
    }
}

/** The contact form. Works signed out. */
class ContactApi(private val client: HttpClient) {

    /**
     * `POST /api/contact`. Fails with `ApiError(400, "invalid_contact_message")` and
     * `ApiError(429, "contact_rate_limited")`.
     */
    suspend fun send(input: ContactInput) {
        client.post("api/contact") {
            contentType(ContentType.Application.Json)
            setBody(
                ContactInput(
                    message = input.message.trim(),
                    name = input.name?.trim()?.ifEmpty { null },
                    email = input.email?.trim()?.ifEmpty { null },
                    website = input.website?.ifEmpty { null },
                ),
            )
            timeout { requestTimeoutMillis = 15_000 }
        }
    }
}
