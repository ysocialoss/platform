package cc.ysocial.shared.api

import cc.ysocial.shared.contract.ServiceStatus
import kotlin.js.JsName
import kotlin.js.JsStatic
import kotlin.js.Promise
import kotlinx.coroutines.MainScope
import web.abort.AbortSignal

/**
 * [StatusApi] for JS/TypeScript. Results are plain objects in the API's JSON shape. See
 * `AuthApi` for errors and aborts.
 */
@JsExport
@JsName("StatusApi")
class StatusApiJs private constructor() {
    companion object {
        private val scope = MainScope()
        private val api = StatusApi(webClient())

        /**
         * Resolves to `{ status, components }`: `status` is `"ok"`, `"degraded"` or
         * `"unavailable"`, `components` maps each dependency to `"ok"`, `"unavailable"` or
         * `"rate_limited"`. Also resolves (not rejects) while the service is down. Works signed out.
         */
        @JsStatic
        fun status(signal: AbortSignal? = null): Promise<dynamic> =
            scope.abortablePromise(signal) { toPlain(ServiceStatus.serializer(), api.status()) }
    }
}
