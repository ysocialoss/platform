package cc.ysocial.shared.api.admin

import cc.ysocial.shared.api.abortablePromise
import cc.ysocial.shared.api.bytesOf
import cc.ysocial.shared.api.fromPlain
import cc.ysocial.shared.api.toPlain
import cc.ysocial.shared.api.webClient
import cc.ysocial.shared.contract.AdminGround
import cc.ysocial.shared.contract.AdminPostDetail
import cc.ysocial.shared.contract.AdminPostPage
import cc.ysocial.shared.contract.AdminPostQuery
import cc.ysocial.shared.contract.ImageFlagPage
import cc.ysocial.shared.contract.SuspectedIncident
import kotlin.js.JsName
import kotlin.js.JsStatic
import kotlin.js.Promise
import kotlinx.coroutines.MainScope
import web.abort.AbortSignal

/**
 * [AdminContentApi] for JS/TypeScript, for the staff dashboard. Results are plain objects in the API's JSON shape.
 * `ground` is `{ type: "terms" | "illegal", ref, facts }`.
 * See `AuthApi` for errors and aborts.
 */
@JsExport
@JsName("AdminContentApi")
class AdminContentApiJs private constructor() {
    companion object {
        private val scope = MainScope()
        private val api = AdminContentApi(webClient())

        /** [query] is `{ q?, type?, author?, authorId?, period?, sort?, page? }`. Resolves to `{ posts, hasNextPage, canModerate, canSetVisibility }`. */
        @JsStatic
        fun posts(query: dynamic, signal: AbortSignal? = null): Promise<dynamic> =
            scope.abortablePromise(signal) { toPlain(AdminPostPage.serializer(), api.posts(fromPlain(AdminPostQuery.serializer(), query))) }

        /** Resolves to `AdminPostDetail`. */
        @JsStatic
        fun post(id: String, signal: AbortSignal? = null): Promise<dynamic> =
            scope.abortablePromise(signal) { toPlain(AdminPostDetail.serializer(), api.post(id)) }

        /** Replaces a post's text. */
        @JsStatic
        fun edit(id: String, content: String, ground: dynamic): Promise<Unit> =
            scope.abortablePromise(null) { api.edit(id, content, fromPlain(AdminGround.serializer(), ground)) }

        /** Only staff and the author still see it. */
        @JsStatic
        fun hide(id: String, ground: dynamic): Promise<Unit> =
            scope.abortablePromise(null) { api.hide(id, fromPlain(AdminGround.serializer(), ground)) }

        /** Undoes [hide]. */
        @JsStatic
        fun unhide(id: String): Promise<Unit> =
            scope.abortablePromise(null) { api.unhide(id) }

        /** Deletes a post and its replies, for good. */
        @JsStatic
        fun remove(id: String, ground: dynamic): Promise<Unit> =
            scope.abortablePromise(null) { api.remove(id, fromPlain(AdminGround.serializer(), ground)) }

        /** A JPEG, PNG or WebP in place of the image [replacing], or in addition without one. */
        @JsStatic
        fun uploadImage(id: String, image: dynamic, fileName: String? = null, replacing: String? = null): Promise<Unit> =
            scope.abortablePromise(null) { api.uploadImage(id, bytesOf(image), fileName ?: (image.name as? String), replacing) }

        /** [kind] is `gif`, `voice`, `song`, `images` or `all`; [imageId] picks one of the images. */
        @JsStatic
        fun removeAttachment(id: String, kind: String, ground: dynamic, imageId: String? = null): Promise<Unit> =
            scope.abortablePromise(null) { api.removeAttachment(id, attachment(kind), fromPlain(AdminGround.serializer(), ground), imageId) }

        /** Resolves to `{ flags, hasNextPage, canRemove }`. */
        @JsStatic
        fun flags(page: Int, signal: AbortSignal? = null): Promise<dynamic> =
            scope.abortablePromise(signal) { toPlain(ImageFlagPage.serializer(), api.flags(page)) }

        /** Drops a flag with its image. */
        @JsStatic
        fun removeFlag(id: String): Promise<Unit> =
            scope.abortablePromise(null) { api.removeFlag(id) }

        /** Turns a flag into a safety incident. Resolves to `{ incident }`. */
        @JsStatic
        fun reportSuspectedAbuse(flagId: String): Promise<dynamic> =
            scope.abortablePromise(null) { toPlain(SuspectedIncident.serializer(), api.reportSuspectedAbuse(flagId)) }
    }
}

private fun attachment(kind: String): AdminContentApi.Attachment =
    requireNotNull(AdminContentApi.Attachment.entries.find { it.id == kind }) { "Unknown attachment: $kind" }
