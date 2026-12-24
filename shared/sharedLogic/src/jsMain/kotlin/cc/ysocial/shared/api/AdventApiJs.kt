package cc.ysocial.shared.api

import cc.ysocial.shared.contract.AdventReward
import cc.ysocial.shared.contract.AdventYear
import kotlin.js.JsName
import kotlin.js.JsStatic
import kotlin.js.Promise
import kotlinx.coroutines.MainScope
import kotlinx.serialization.builtins.ListSerializer
import web.abort.AbortSignal

/** [AdventApi] for JS/TypeScript. See `AuthApi` for errors and aborts. */
@JsExport
@JsName("AdventApi")
class AdventApiJs private constructor() {
    companion object {
        private val scope = MainScope()
        private val api = AdventApi(webClient())

        /** Resolves to `{ year, opened }`: the doors opened in [year]. */
        @JsStatic
        fun year(year: Int, signal: AbortSignal? = null): Promise<dynamic> =
            scope.abortablePromise(signal) { toPlain(AdventYear.serializer(), api.year(year)) }

        /** Opens a door on its own day. Resolves to `{ year, opened }`. */
        @JsStatic
        fun open(year: Int, day: Int): Promise<dynamic> =
            scope.abortablePromise(null) { toPlain(AdventYear.serializer(), api.open(year, day)) }

        /** Rewards of all years. Resolves to `{ year, day, enabled, doorsOpened }[]`. */
        @JsStatic
        fun rewards(signal: AbortSignal? = null): Promise<dynamic> =
            scope.abortablePromise(signal) { toPlain(ListSerializer(AdventReward.serializer()), api.rewards()) }

        /** Whether others see a reward. Resolves to all rewards, like `rewards`. */
        @JsStatic
        fun show(year: Int, day: Int, enabled: Boolean): Promise<dynamic> =
            scope.abortablePromise(null) { toPlain(ListSerializer(AdventReward.serializer()), api.show(AdventReward(year, day), enabled)) }
    }
}
