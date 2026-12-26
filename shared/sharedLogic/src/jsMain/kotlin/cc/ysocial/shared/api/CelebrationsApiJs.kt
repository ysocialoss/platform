package cc.ysocial.shared.api

import cc.ysocial.shared.contract.Celebrations
import kotlin.js.JsName
import kotlin.js.JsStatic
import kotlin.js.Promise
import kotlinx.coroutines.MainScope
import web.abort.AbortSignal

/** [CelebrationsApi] for JS/TypeScript. See `AuthApi` for errors and aborts. */
@JsExport
@JsName("CelebrationsApi")
class CelebrationsApiJs private constructor() {
    companion object {
        private val scope = MainScope()
        private val api = CelebrationsApi(webClient())

        /**
         * What's celebrated today. Resolves to `Celebrations`, with the server's clock in `now`.
         * Works signed out.
         */
        @JsStatic
        fun today(signal: AbortSignal? = null): Promise<dynamic> =
            scope.abortablePromise(signal) { toPlain(Celebrations.serializer(), api.today()) }
    }
}
