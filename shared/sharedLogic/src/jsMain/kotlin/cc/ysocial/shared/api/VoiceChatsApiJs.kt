package cc.ysocial.shared.api

import kotlin.js.JsName
import kotlin.js.JsStatic
import kotlin.js.Promise
import kotlinx.coroutines.MainScope
import web.abort.AbortSignal

/**
 * [VoiceChatsApi] for JS/TypeScript. Start a voice chat with `PostsApi.publish` and
 * `PostInput.voiceChat`; a chat is known by its post's id. See `AuthApi` for errors and aborts.
 */
@JsExport
@JsName("VoiceChatsApi")
class VoiceChatsApiJs private constructor() {
    companion object {
        private val scope = MainScope()
        private val api = VoiceChatsApi(webClient())

        /** Whether the server has voice chats turned on. */
        @JsStatic
        fun available(signal: AbortSignal? = null): Promise<Boolean> =
            scope.abortablePromise(signal) { api.available() }

        /** Resolves to `{ postId, hostId, audience, startedAt, endedAt, participantCount, participants }`. */
        @JsStatic
        fun state(postId: String, signal: AbortSignal? = null): Promise<dynamic> =
            scope.abortablePromise(signal) { toPlain(VoiceChatState.serializer(), api.state(postId)) }

        /** Lets the viewer into the chat's LiveKit room. Resolves to `{ url, token, expiresAt }`. */
        @JsStatic
        fun join(postId: String, signal: AbortSignal? = null): Promise<dynamic> =
            scope.abortablePromise(signal) { toPlain(VoiceChatTicket.serializer(), api.join(postId)) }

        /** For the host: ends it for everybody. */
        @JsStatic
        fun end(postId: String): Promise<Unit> =
            scope.abortablePromise(null) { api.end(postId) }

        /** Shows the others that the viewer hears nobody. */
        @JsStatic
        fun setDeafened(postId: String, deafened: Boolean): Promise<Unit> =
            scope.abortablePromise(null) { api.setDeafened(postId, deafened) }

        /** Shows the others whose screens the viewer watches, by user id. */
        @JsStatic
        fun setWatching(postId: String, userIds: Array<String>): Promise<Unit> =
            scope.abortablePromise(null) { api.setWatching(postId, userIds.toList()) }

        /** For the host: mutes someone for everybody. */
        @JsStatic
        fun setMuted(postId: String, userId: String, muted: Boolean): Promise<Unit> =
            scope.abortablePromise(null) { api.setMuted(postId, userId, muted) }

        /** For the host: removes someone. They can't come back. */
        @JsStatic
        fun remove(postId: String, userId: String): Promise<Unit> =
            scope.abortablePromise(null) { api.remove(postId, userId) }

        /** Votes to remove someone, or takes the vote back. Resolves to `{ votes, needed, kicked }`. */
        @JsStatic
        fun voteToKick(postId: String, userId: String, vote: Boolean): Promise<dynamic> =
            scope.abortablePromise(null) { toPlain(KickVote.serializer(), api.voteToKick(postId, userId, vote)) }
    }
}
