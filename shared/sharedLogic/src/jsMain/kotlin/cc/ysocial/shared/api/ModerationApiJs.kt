package cc.ysocial.shared.api

import cc.ysocial.shared.contract.ModerationDecision
import cc.ysocial.shared.contract.ModerationNotices
import kotlin.js.JsName
import kotlin.js.JsStatic
import kotlin.js.Promise
import kotlinx.coroutines.MainScope
import web.abort.AbortSignal

/** [ModerationApi] for JS/TypeScript. See `AuthApi` for errors and aborts. */
@JsExport
@JsName("ModerationApi")
class ModerationApiJs private constructor() {
    companion object {
        private val scope = MainScope()
        private val api = ModerationApi(webClient())

        /** Resolves to `{ decisions, reportUpdates, unseen }`, the latest first. */
        @JsStatic
        fun notices(signal: AbortSignal? = null): Promise<dynamic> =
            scope.abortablePromise(signal) { toPlain(ModerationNotices.serializer(), api.notices()) }

        /** Nothing is new anymore. */
        @JsStatic
        fun markSeen(): Promise<Unit> =
            scope.abortablePromise(null) { api.markSeen() }

        /** One decision about the viewer. Resolves to `ModerationDecision`. */
        @JsStatic
        fun decision(id: String, signal: AbortSignal? = null): Promise<dynamic> =
            scope.abortablePromise(signal) { toPlain(ModerationDecision.serializer(), api.decision(id)) }

        /** Asks for a decision to be looked at again, once per decision. [text] has 10 to 2000 characters. */
        @JsStatic
        fun appeal(decisionId: String, text: String): Promise<Unit> =
            scope.abortablePromise(null) { api.appeal(decisionId, text) }
    }
}
