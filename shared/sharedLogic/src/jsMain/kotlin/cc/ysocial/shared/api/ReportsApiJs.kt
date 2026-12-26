package cc.ysocial.shared.api

import cc.ysocial.shared.contract.ReportInput
import cc.ysocial.shared.contract.ReportResult
import kotlin.js.JsName
import kotlin.js.JsStatic
import kotlin.js.Promise
import kotlinx.coroutines.MainScope
import web.abort.AbortSignal

/** [ReportsApi] for JS/TypeScript. See `AuthApi` for errors and aborts. */
@JsExport
@JsName("ReportsApi")
class ReportsApiJs private constructor() {
    companion object {
        private val scope = MainScope()
        private val api = ReportsApi(webClient())

        /**
         * Reports a post. [input] is `{ reason, details?, legalGround?, goodFaith? }` with the API's
         * values, e.g. `"spam"`. Resolves to `{ status, reference }`.
         */
        @JsStatic
        fun reportPost(postId: String, input: dynamic): Promise<dynamic> =
            scope.abortablePromise(null) { toPlain(ReportResult.serializer(), api.reportPost(postId, fromPlain(ReportInput.serializer(), input))) }

        /**
         * Reports anything. [target] is `{ type: "post" | "user", id }` or `{ type: "message",
         * conversationId, messageId, messages: { id, text }[] }`; [input] is as for `reportPost`.
         * Resolves to `{ status, reference }`.
         */
        @JsStatic
        fun report(target: dynamic, input: dynamic): Promise<dynamic> =
            scope.abortablePromise(null) { toPlain(ReportResult.serializer(), api.report(fromPlain(ReportTarget.serializer(), target), fromPlain(ReportInput.serializer(), input))) }

        /** Resolves to `{ reasons, maxContextMessages }`. Works signed out. */
        @JsStatic
        fun reasons(signal: AbortSignal? = null): Promise<dynamic> =
            scope.abortablePromise(signal) { toPlain(ReportReasons.serializer(), api.reasons()) }

        /**
         * A report from someone without an account. [input] is `{ url, reason, details, legalGround?,
         * name?, email? }`; sending it confirms that it is accurate. Resolves to `{ reference, receivedAt, statusToken }`.
         */
        @JsStatic
        fun reportPublicly(input: dynamic): Promise<dynamic> =
            scope.abortablePromise(null) { toPlain(PublicReportReceipt.serializer(), api.reportPublicly(fromPlain(PublicReportInput.serializer(), input))) }

        /**
         * What became of a public report, by its `statusToken`. Resolves to `{ reference, targetType,
         * reason, status, actionTaken, resolvedAt, receivedAt }`.
         */
        @JsStatic
        fun status(token: String, signal: AbortSignal? = null): Promise<dynamic> =
            scope.abortablePromise(signal) { toPlain(PublicReportStatus.serializer(), api.status(token)) }
    }
}
