package cc.ysocial.shared.api

import cc.ysocial.shared.contract.NotificationsPage
import kotlin.js.JsName
import kotlin.js.JsStatic
import kotlin.js.Promise
import kotlinx.coroutines.MainScope
import web.abort.AbortSignal

/** [NotificationsApi] for JS/TypeScript. See `AuthApi` for errors and aborts. */
@JsExport
@JsName("NotificationsApi")
class NotificationsApiJs private constructor() {
    companion object {
        private val scope = MainScope()
        private val api = NotificationsApi(webClient())

        /**
         * Newest first, only [unread] ones if asked. Resolves to `{ notifications, unreadCount,
         * hideContent, nextCursor }`.
         */
        @JsStatic
        fun list(cursor: String? = null, unread: Boolean = false, signal: AbortSignal? = null): Promise<dynamic> =
            scope.abortablePromise(signal) { toPlain(NotificationsPage.serializer(), api.list(cursor, unread)) }

        /** Marks one as read. */
        @JsStatic
        fun markRead(id: String): Promise<Unit> =
            scope.abortablePromise(null) { api.markRead(id) }

        /** Marks everything up to and including [through], a notification's `createdAt`, as read. */
        @JsStatic
        fun markAllRead(through: String): Promise<Unit> =
            scope.abortablePromise(null) { api.markAllRead(through) }
    }
}
