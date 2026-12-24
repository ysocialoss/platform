package cc.ysocial.shared.api.admin

import cc.ysocial.shared.contract.AdminAppeals
import cc.ysocial.shared.contract.AdminReportDetail
import cc.ysocial.shared.contract.AdminReportPage
import cc.ysocial.shared.contract.AdminReportQuery
import cc.ysocial.shared.contract.AdminVoiceChats
import cc.ysocial.shared.contract.ContactMessages
import cc.ysocial.shared.contract.ReportResolution
import cc.ysocial.shared.contract.ReportSummary
import cc.ysocial.shared.contract.SafetyIncidentChange
import cc.ysocial.shared.contract.SafetyIncidents
import cc.ysocial.shared.network.decode
import io.ktor.client.HttpClient
import io.ktor.client.request.delete
import io.ktor.client.request.parameter
import io.ktor.client.request.patch
import io.ktor.client.request.post
import kotlinx.serialization.Serializable

/** What staff have to look at: reports, appeals, safety incidents, contact messages and voice chats. */
class AdminModerationApi(private val client: HttpClient) {

    /** `GET /api/admin/reports` */
    suspend fun reports(query: AdminReportQuery = AdminReportQuery()): AdminReportPage = client.load("reports") {
        parameter("status", query.status)
        parameter("type", query.type)
        parameter("reason", query.reason)
        parameter("sort", query.sort)
        parameter("targetUserId", query.targetUserId)
        parameter("page", query.page)
    }.decode()

    /** `GET /api/admin/reports/summary` */
    suspend fun reportSummary(): ReportSummary = client.load("reports/summary").decode()

    /** `GET /api/admin/reports/:id`. Fails with `ApiError(404, "report_not_found")`. */
    suspend fun report(id: String): AdminReportDetail = client.load("reports/${id.segment}").decode()

    /**
     * `POST /api/admin/reports/:id/resolve`: closes every open report on the same content. Fails with
     * `ApiError(409, "report_closed")`, `ApiError(400, "ground_required")`, and
     * `ApiError(403, "independent_post_report_required")` for moderators on a report of their own.
     */
    suspend fun resolveReport(id: String, resolution: ReportResolution) {
        client.post("api/admin/reports/${id.segment}/resolve") { json(resolution) }
    }

    /** `POST /api/admin/reports/:id/escalate`: notes that it was passed on to an [authority]. */
    suspend fun escalateReport(id: String, authority: String, reference: String) {
        client.post("api/admin/reports/${id.segment}/escalate") { json(EscalationRequest(authority, reference)) }
    }

    /** `POST /api/admin/reports/:id/reopen`. Fails with `ApiError(409, "report_already_open")`. */
    suspend fun reopenReport(id: String) {
        client.post("api/admin/reports/${id.segment}/reopen")
    }

    /** `GET /api/admin/appeals`. [status] is `open`, `upheld`, `reversed` or `all`. */
    suspend fun appeals(status: String = "open"): AdminAppeals =
        client.load("appeals") { parameter("status", status) }.decode()

    /**
     * `POST /api/admin/appeals/:id/resolve`: upholds the decision or, with [reversed], undoes it. The user
     * receives [note]. Fails with `ApiError(409, "appeal_closed")` or `ApiError(409, "independent_review_required")`.
     */
    suspend fun resolveAppeal(id: String, reversed: Boolean, note: String) {
        client.post("api/admin/appeals/${id.segment}/resolve") {
            json(AppealRequest(if (reversed) "reversed" else "upheld", note))
        }
    }

    /** `GET /api/admin/safety/incidents`. Admins only. */
    suspend fun incidents(): SafetyIncidents = client.load("safety/incidents").decode()

    /** `PATCH /api/admin/safety/incidents/:id`. Admins only. */
    suspend fun updateIncident(id: String, change: SafetyIncidentChange) {
        client.patch("api/admin/safety/incidents/${id.segment}") { json(change) }
    }

    /** `GET /api/admin/contact`, unanswered ones first. Admins only. */
    suspend fun contactMessages(): ContactMessages = client.load("contact").decode()

    /** `PATCH /api/admin/contact/:id`. Admins only. */
    suspend fun setContactHandled(id: String, handled: Boolean) {
        client.patch("api/admin/contact/${id.segment}") { json(HandledRequest(handled)) }
    }

    /** `DELETE /api/admin/contact/:id`. Admins only. */
    suspend fun removeContactMessage(id: String) {
        client.delete("api/admin/contact/${id.segment}")
    }

    /** `GET /api/admin/voice-chats` */
    suspend fun voiceChats(): AdminVoiceChats = client.load("voice-chats").decode()

    /** `POST /api/admin/voice-chats/:postId/end`. Fails with `ApiError(410, "voice_chat_ended")`. */
    suspend fun endVoiceChat(postId: String) {
        client.post("api/admin/voice-chats/${postId.segment}/end")
    }

    @Serializable
    private data class EscalationRequest(val authority: String, val reference: String)

    @Serializable
    private data class AppealRequest(val outcome: String, val note: String)

    @Serializable
    private data class HandledRequest(val handled: Boolean)
}
