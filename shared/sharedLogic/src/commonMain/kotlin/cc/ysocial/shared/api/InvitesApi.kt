package cc.ysocial.shared.api

import cc.ysocial.shared.network.decode
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.http.encodeURLPathPart
import kotlin.time.Instant
import kotlinx.serialization.Serializable

/** The viewer's permanent invite link, `<site>/invite/<code>`. Any number of people can use it. */
@Serializable
data class ReferralLink(val code: String, val createdAt: String)

@Serializable
data class InvitePerson(val handle: String, val displayName: String = "")

/** Someone who joined through the viewer's link. [joinedAt] is ISO 8601. */
@Serializable
data class ReferredPerson(val handle: String, val displayName: String = "", val joinedAt: String) {
    val joinedAtMillis: Long? get() = runCatching { Instant.parse(joinedAt).toEpochMilliseconds() }.getOrNull()
}

/** [joined] counts everyone; [people] has only the latest of them. */
@Serializable
data class Referrals(
    val link: ReferralLink,
    val joined: Int = 0,
    val people: List<ReferredPerson> = emptyList(),
)

/** Whether an invite still works, and whose it is. */
@Serializable
data class InviteCheck(val valid: Boolean, val inviter: InvitePerson? = null)

/** The viewer's referral link. Reading or changing it fails with `account_on_hold` while on hold. */
class InvitesApi(private val client: HttpClient) {

    /** `GET /api/invites`. */
    suspend fun referrals(): Referrals = client.get("api/invites").decode()

    /** `POST /api/invites/reset`: a new link; the old one stops working. */
    suspend fun reset(): ReferralLink = client.post("api/invites/reset").decode<ResetResponse>().link

    /** `GET /api/invites/:code`, for anyone. */
    suspend fun check(code: String): InviteCheck = client.get("api/invites/${code.encodeURLPathPart()}").decode()

    @Serializable
    private data class ResetResponse(val link: ReferralLink)

    companion object {
        private val code = Regex("[A-Za-z0-9_-]{16,64}")

        /** The code in an invite link, or in what someone typed. Null when there's none. */
        fun codeIn(text: String): String? =
            text.trim().substringBefore('?').substringBefore('#').trimEnd('/').substringAfterLast('/').takeIf(code::matches)
    }
}
