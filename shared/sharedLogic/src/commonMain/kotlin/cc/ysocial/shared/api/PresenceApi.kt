package cc.ysocial.shared.api

import cc.ysocial.shared.network.ApiError
import cc.ysocial.shared.network.decode
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** What others see next to someone's picture. */
@Serializable
enum class PresenceStatus(val id: String) {
    @SerialName("online") Online("online"),
    @SerialName("idle") Idle("idle"),
    @SerialName("dnd") DoNotDisturb("dnd"),
    @SerialName("offline") Offline("offline"),
    ;

    companion object {
        fun of(id: String?): PresenceStatus? = entries.find { it.id == id }
    }
}

data class PresenceLookup(val statuses: Map<String, PresenceStatus>, val mobile: Set<String>)

/** Who is around. Needs an approved account; friends (who follow each other) see each other's status. */
class PresenceApi(private val client: HttpClient) {
    private var mobileUnsupported = false

    /** `GET /api/presence`: the status the viewer chose. */
    @Throws(Exception::class)
    suspend fun status(): PresenceStatus = client.get("api/presence").decode<Status>().status

    /** `PUT /api/presence`. Their other devices hear about it over the DM socket (`status`). */
    @Throws(Exception::class)
    suspend fun setStatus(status: PresenceStatus) {
        client.put("api/presence") {
            contentType(ContentType.Application.Json)
            setBody(Status(status))
        }
    }

    /**
     * `POST /api/presence/seen`: the viewer is using the app, or left it open ([away]). They count as
     * offline [SEEN_SECONDS] after the last one, so send it every [HEARTBEAT_SECONDS].
     */
    @Throws(Exception::class)
    suspend fun seen(away: Boolean, mobile: Boolean = false) {
        if (mobile && !mobileUnsupported) {
            try {
                client.post("api/presence/seen") {
                    contentType(ContentType.Application.Json)
                    setBody(MobileSeen(away, MOBILE))
                }
                return
            } catch (error: ApiError) {
                if (error.status != 400) throw error
                mobileUnsupported = true
            }
        }
        client.post("api/presence/seen") {
            contentType(ContentType.Application.Json)
            setBody(Seen(away))
        }
    }

    /** `GET /api/presence/users?ids=`: the status of up to [MAX_USERS] people. Only friends are in the answer. */
    @Throws(Exception::class)
    suspend fun users(ids: List<String>): Map<String, PresenceStatus> = lookup(ids).statuses

    @Throws(Exception::class)
    suspend fun lookup(ids: List<String>): PresenceLookup {
        require(ids.size <= MAX_USERS) { "At most $MAX_USERS people at once" }
        val found = client.get("api/presence/users") { parameter("ids", ids.joinToString(",")) }.decode<Users>()
        val statuses = found.statuses.mapNotNull { (id, status) -> PresenceStatus.of(status)?.let { id to it } }.toMap()
        return PresenceLookup(statuses, found.mobile.filterTo(HashSet()) { statuses[it] == PresenceStatus.Online })
    }

    companion object {
        const val MAX_USERS = 100
        const val HEARTBEAT_SECONDS = 45
        const val SEEN_SECONDS = 150
        private const val MOBILE = "mobile"
    }

    @Serializable
    private data class Status(val status: PresenceStatus)

    @Serializable
    private data class Seen(val away: Boolean)

    @Serializable
    private data class MobileSeen(val away: Boolean, val client: String)

    @Serializable
    private data class Users(val statuses: Map<String, String> = emptyMap(), val mobile: List<String> = emptyList())
}
