package cc.ysocial.shared.api

import kotlin.js.JsName
import kotlin.js.JsStatic
import kotlin.js.Promise
import kotlinx.coroutines.MainScope
import web.abort.AbortSignal

/** [InvitesApi] for JS/TypeScript. See `AuthApi` for errors and aborts. */
@JsExport
@JsName("InvitesApi")
class InvitesApiJs private constructor() {
    companion object {
        private val scope = MainScope()
        private val api = InvitesApi(webClient())

        /** Resolves to `{ allowance, used, remaining, invites }`. */
        @JsStatic
        fun list(signal: AbortSignal? = null): Promise<dynamic> =
            scope.abortablePromise(signal) { toPlain(InviteList.serializer(), api.list()) }

        /** Resolves to the new `Invite`. */
        @JsStatic
        fun create(): Promise<dynamic> =
            scope.abortablePromise(null) { toPlain(Invite.serializer(), api.create()) }

        /** The link stops working. It still counts as used. */
        @JsStatic
        fun revoke(id: String): Promise<Unit> =
            scope.abortablePromise(null) { api.revoke(id) }

        /** Resolves to `{ valid, inviter }`. Works signed out. */
        @JsStatic
        fun check(code: String, signal: AbortSignal? = null): Promise<dynamic> =
            scope.abortablePromise(signal) { toPlain(InviteCheck.serializer(), api.check(code)) }

        /** Approves the viewer's account, which waits for that. */
        @JsStatic
        fun redeem(code: String): Promise<Unit> =
            scope.abortablePromise(null) { api.redeem(code) }
    }
}
