package cc.ysocial.shared.api

import kotlin.js.JsName
import kotlin.js.JsStatic
import kotlin.js.Promise
import kotlinx.coroutines.MainScope
import kotlinx.serialization.builtins.ListSerializer
import web.abort.AbortSignal

/** [NotificationSettingsApi] for JS/TypeScript. Kinds are the API's names, e.g. `"dm_message"`. See `AuthApi` for errors and aborts. */
@JsExport
@JsName("NotificationSettingsApi")
class NotificationSettingsApiJs private constructor() {
    companion object {
        private val scope = MainScope()
        private val api = NotificationSettingsApi(webClient())

        /** The kinds that are turned off. */
        @JsStatic
        fun muted(signal: AbortSignal? = null): Promise<dynamic> =
            scope.abortablePromise(signal) { kinds(api.muted()) }

        /** Resolves to the kinds that are off afterwards. */
        @JsStatic
        fun setEnabled(kind: String, enabled: Boolean): Promise<dynamic> =
            scope.abortablePromise(null) { kinds(api.setEnabled(fromPlain(NotificationSetting.serializer(), kind), enabled)) }

        /** Hides what notifications are about, on every device. */
        @JsStatic
        fun setContentHidden(hidden: Boolean): Promise<Unit> =
            scope.abortablePromise(null) { api.setContentHidden(hidden) }

        /**
         * Resolves to `{ publicKey, subscribed, hideContent, promptDismissed }`; `subscribed` is about
         * this device's [endpoint].
         */
        @JsStatic
        fun pushConfig(endpoint: String? = null, signal: AbortSignal? = null): Promise<dynamic> =
            scope.abortablePromise(signal) { toPlain(PushConfig.serializer(), api.pushConfig(endpoint)) }

        /** Sends this device's notifications to [subscription], a `PushSubscription.toJSON()`. */
        @JsStatic
        fun subscribe(subscription: dynamic): Promise<Unit> =
            scope.abortablePromise(null) { api.subscribe(fromPlain(PushSubscription.serializer(), subscription)) }

        /** Stops sending to [endpoint]. */
        @JsStatic
        fun unsubscribe(endpoint: String): Promise<Unit> =
            scope.abortablePromise(null) { api.unsubscribe(endpoint) }

        /** Don't ask to turn push on again, on any device. */
        @JsStatic
        fun dismissPushPrompt(): Promise<Unit> =
            scope.abortablePromise(null) { api.dismissPushPrompt() }
    }
}

private fun kinds(settings: Set<NotificationSetting>): dynamic =
    toPlain(ListSerializer(NotificationSetting.serializer()), settings.toList())
