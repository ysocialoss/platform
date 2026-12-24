package cc.ysocial.shared.api

import cc.ysocial.shared.contract.LegalCategory
import cc.ysocial.shared.contract.ReportInput
import cc.ysocial.shared.contract.ReportReason
import cc.ysocial.shared.contract.ReportResult
import cc.ysocial.shared.contract.serialization.LenientListSerializer
import cc.ysocial.shared.network.decode
import io.ktor.client.HttpClient
import io.ktor.client.plugins.timeout
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.encodeURLPathPart
import kotlinx.serialization.Serializable

/** Reports to the moderators. The person reported doesn't see who sent it. */
class ReportsApi(private val client: HttpClient) {

    /**
     * `POST /api/reports` for a post. [input] must be complete ([ReportInput.isComplete]). Reporting
     * the same post again files nothing new ([ReportResult.alreadyReported]).
     *
     * Fails with `ApiError(404, "post_not_found")`, `ApiError(409, "own_content")` for the viewer's
     * own posts, and `ApiError(429, "report_rate_limited")` after too many reports.
     */
    suspend fun reportPost(postId: String, input: ReportInput): ReportResult = report(ReportTarget.post(postId), input)

    /** `POST /api/reports` for anything that can be reported; see [reportPost]. */
    suspend fun report(target: ReportTarget, input: ReportInput): ReportResult {
        require(input.isComplete) { "The report is incomplete" }
        val illegal = input.reason == ReportReason.Illegal
        return client.post("api/reports") {
            contentType(ContentType.Application.Json)
            setBody(
                ReportRequest(
                    reason = input.reason,
                    details = input.details.trim(),
                    target = target,
                    legalGround = input.legalGround.takeIf { illegal },
                    goodFaith = true.takeIf { illegal },
                ),
            )
        }.decode()
    }

    /** `GET /api/reports/reasons`. Works signed out. Reasons this version doesn't know are left out. */
    suspend fun reasons(): ReportReasons = client.get("api/reports/reasons").decode()

    /**
     * `POST /api/reports/public`, for people without an account. Sending it confirms that it is
     * accurate and complete. Fails with `ApiError(400, "invalid_report_url")`,
     * `ApiError(400, "notifier_contact_required")` without the name and email it needs, and
     * `ApiError(429, ...)` after too many.
     */
    suspend fun reportPublicly(input: PublicReportInput): PublicReportReceipt =
        client.post("api/reports/public") {
            contentType(ContentType.Application.Json)
            setBody(
                PublicReportRequest(
                    url = input.url.trim(),
                    reason = input.reason,
                    details = input.details.trim(),
                    goodFaith = true,
                    legalGround = input.legalGround.takeIf { input.reason == ReportReason.Illegal },
                    name = input.name?.trim()?.ifEmpty { null },
                    email = input.email?.trim()?.ifEmpty { null },
                ),
            )
            timeout { requestTimeoutMillis = 15_000 }
        }.decode()

    /**
     * `GET /api/reports/status/:token`, with a [PublicReportReceipt.statusToken]. Fails with
     * `ApiError(404, "report_not_found")`.
     */
    suspend fun status(token: String): PublicReportStatus =
        client.get("api/reports/status/${token.encodeURLPathPart()}").decode()
}

/** `GET /api/reports/reasons`: the [reasons] the server takes, and how many messages may go along with a reported one. */
@Serializable
data class ReportReasons(
    @Serializable(with = ReportReasonListSerializer::class)
    val reasons: List<ReportReason> = emptyList(),
    val maxContextMessages: Int = ReportTarget.MAX_CONTEXT,
)

internal object ReportReasonListSerializer : LenientListSerializer<ReportReason>(ReportReason.serializer())

/**
 * A report from someone without an account, about the post or profile at [url]. [name] and [email]
 * may only be left out for [LegalCategory.ChildSexualAbuse].
 */
@Serializable
data class PublicReportInput(
    val url: String,
    val reason: ReportReason,
    val details: String,
    val legalGround: LegalCategory? = null,
    val name: String? = null,
    val email: String? = null,
)

/** Confirms a public report. [statusToken] is the only way to look it up again, see [ReportsApi.status]. */
@Serializable
data class PublicReportReceipt(val reference: String, val receivedAt: String, val statusToken: String)

/** What became of a public report. Times are ISO 8601. */
@Serializable
data class PublicReportStatus(
    val reference: String,
    /** `post`, `user` or `message`. */
    val targetType: String,
    val reason: String,
    /** `open`, `resolved` or `dismissed`. */
    val status: String,
    val actionTaken: Boolean = false,
    val resolvedAt: String? = null,
    val receivedAt: String,
)

@Serializable
private data class PublicReportRequest(
    val url: String,
    val reason: ReportReason,
    val details: String,
    val goodFaith: Boolean,
    val legalGround: LegalCategory? = null,
    val name: String? = null,
    val email: String? = null,
)

/** What's reported. */
@Serializable
@ConsistentCopyVisibility
data class ReportTarget private constructor(
    val type: String,
    val id: String? = null,
    val conversationId: String? = null,
    val messageId: String? = null,
    val messages: List<ReportedMessage>? = null,
) {
    companion object {
        /** Messages before the reported one that may go along, at most. */
        const val MAX_CONTEXT = 5

        fun post(id: String) = ReportTarget("post", id = id)

        fun user(id: String) = ReportTarget("user", id = id)

        /**
         * A chat message. The moderators can't read chats, so a readable copy goes along: [messages]
         * ends with the reported one, after up to [MAX_CONTEXT] of the same person's before it.
         */
        fun message(conversationId: String, messages: List<ReportedMessage>) =
            ReportTarget("message", conversationId = conversationId, messageId = messages.last().id, messages = messages)
    }
}

/** A decrypted chat message in a report. */
@Serializable
data class ReportedMessage(val id: String, val text: String)

@Serializable
private data class ReportRequest(
    val reason: ReportReason,
    val details: String,
    val target: ReportTarget,
    val legalGround: LegalCategory? = null,
    val goodFaith: Boolean? = null,
)
