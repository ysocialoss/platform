package cc.ysocial.shared.api

import cc.ysocial.shared.contract.Operator
import cc.ysocial.shared.contract.Terms
import kotlin.js.JsName
import kotlin.js.JsStatic
import kotlin.js.Promise
import kotlinx.coroutines.MainScope
import web.abort.AbortSignal

/** [LegalApi] for JS/TypeScript. Works signed out. See `AuthApi` for errors and aborts. */
@JsExport
@JsName("LegalApi")
class LegalApiJs private constructor() {
    companion object {
        private val scope = MainScope()
        private val api = LegalApi(webClient())

        /** Who runs the server. Resolves to `{ name, address, email, hashMatching, contacts: { privacy, abuse } }`. */
        @JsStatic
        fun operator(signal: AbortSignal? = null): Promise<dynamic> =
            scope.abortablePromise(signal) { toPlain(Operator.serializer(), api.operator()) }

        /** Resolves to `{ version, clauses: { id, title }[], legalCategories }`. */
        @JsStatic
        fun terms(signal: AbortSignal? = null): Promise<dynamic> =
            scope.abortablePromise(signal) { toPlain(Terms.serializer(), api.terms()) }
    }
}
