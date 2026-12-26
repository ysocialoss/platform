package cc.ysocial.shared.api.admin

import cc.ysocial.shared.api.abortablePromise
import cc.ysocial.shared.api.fromPlain
import cc.ysocial.shared.api.toPlain
import cc.ysocial.shared.api.webClient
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
import kotlin.js.JsName
import kotlin.js.JsStatic
import kotlin.js.Promise
import kotlinx.coroutines.MainScope
import web.abort.AbortSignal

/**
 * [AdminModerationApi] for JS/TypeScript, for the staff dashboard. Results are plain objects in the API's JSON shape.
 * See `AuthApi` for errors and aborts.
 */
@JsExport
@JsName("AdminModerationApi")
class AdminModerationApiJs private constructor() {
    companion object {
        private val scope = MainScope()
        private val api = AdminModerationApi(webClient())

        /** [query] is `{ status?, type?, reason?, sort?, targetUserId?, page? }`. Resolves to `{ reports, hasNextPage, canResolve, canAct }`. */
        @JsStatic
        fun reports(query: dynamic, signal: AbortSignal? = null): Promise<dynamic> =
            scope.abortablePromise(signal) { toPlain(AdminReportPage.serializer(), api.reports(fromPlain(AdminReportQuery.serializer(), query))) }

        /** Resolves to `{ open }`. */
        @JsStatic
        fun reportSummary(signal: AbortSignal? = null): Promise<dynamic> =
            scope.abortablePromise(signal) { toPlain(ReportSummary.serializer(), api.reportSummary()) }

        /** Resolves to `AdminReportDetail`. */
        @JsStatic
        fun report(id: String, signal: AbortSignal? = null): Promise<dynamic> =
            scope.abortablePromise(signal) { toPlain(AdminReportDetail.serializer(), api.report(id)) }

        /** Closes every open report on the same content; see `ReportResolution`. */
        @JsStatic
        fun resolveReport(id: String, resolution: dynamic): Promise<Unit> =
            scope.abortablePromise(null) { api.resolveReport(id, fromPlain(ReportResolution.serializer(), resolution)) }

        /** Notes that a report was passed on to an [authority]. */
        @JsStatic
        fun escalateReport(id: String, authority: String, reference: String): Promise<Unit> =
            scope.abortablePromise(null) { api.escalateReport(id, authority, reference) }

        /** Opens a closed report again. */
        @JsStatic
        fun reopenReport(id: String): Promise<Unit> =
            scope.abortablePromise(null) { api.reopenReport(id) }

        /** [status] is `open`, `upheld`, `reversed` or `all`. Resolves to `{ appeals }`. */
        @JsStatic
        fun appeals(status: String, signal: AbortSignal? = null): Promise<dynamic> =
            scope.abortablePromise(signal) { toPlain(AdminAppeals.serializer(), api.appeals(status)) }

        /** Upholds the decision or, with [reversed], undoes it. The user receives [note]. */
        @JsStatic
        fun resolveAppeal(id: String, reversed: Boolean, note: String): Promise<Unit> =
            scope.abortablePromise(null) { api.resolveAppeal(id, reversed, note) }

        /** Resolves to `{ incidents }`. */
        @JsStatic
        fun incidents(signal: AbortSignal? = null): Promise<dynamic> =
            scope.abortablePromise(signal) { toPlain(SafetyIncidents.serializer(), api.incidents()) }

        /** [change] is `{ bkaRef?, ncmecRef?, hold?, note? }`. */
        @JsStatic
        fun updateIncident(id: String, change: dynamic): Promise<Unit> =
            scope.abortablePromise(null) { api.updateIncident(id, fromPlain(SafetyIncidentChange.serializer(), change)) }

        /** Resolves to `{ messages }`. */
        @JsStatic
        fun contactMessages(signal: AbortSignal? = null): Promise<dynamic> =
            scope.abortablePromise(signal) { toPlain(ContactMessages.serializer(), api.contactMessages()) }

        /** Marks a message as answered, or not. */
        @JsStatic
        fun setContactHandled(id: String, handled: Boolean): Promise<Unit> =
            scope.abortablePromise(null) { api.setContactHandled(id, handled) }

        /** Deletes a message. */
        @JsStatic
        fun removeContactMessage(id: String): Promise<Unit> =
            scope.abortablePromise(null) { api.removeContactMessage(id) }

        /** Resolves to `{ available, server, maxParticipants, live, recent }`. */
        @JsStatic
        fun voiceChats(signal: AbortSignal? = null): Promise<dynamic> =
            scope.abortablePromise(signal) { toPlain(AdminVoiceChats.serializer(), api.voiceChats()) }

        /** Closes the room for everyone. */
        @JsStatic
        fun endVoiceChat(postId: String): Promise<Unit> =
            scope.abortablePromise(null) { api.endVoiceChat(postId) }
    }
}
