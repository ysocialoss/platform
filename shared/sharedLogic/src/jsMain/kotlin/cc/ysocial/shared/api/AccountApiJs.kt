package cc.ysocial.shared.api

import cc.ysocial.shared.contract.BannerCrop
import kotlin.js.JsName
import kotlin.js.JsStatic
import kotlin.js.Promise
import kotlinx.coroutines.MainScope
import kotlinx.serialization.builtins.ListSerializer
import web.abort.AbortSignal

/**
 * [AccountApi] for JS/TypeScript: the viewer's profile, its pictures, the data export and deleting
 * the account. Results are plain objects in the API's JSON shape. See `AuthApi` for errors and aborts.
 */
@JsExport
@JsName("AccountApi")
class AccountApiJs private constructor() {
    companion object {
        private val scope = MainScope()
        private val api = AccountApi(webClient())

        /** The largest banner the server takes, in bytes. */
        @JsStatic
        val MAX_BANNER_BYTES: Int = AccountApi.MAX_BANNER_BYTES

        @JsStatic
        val MAX_BIO: Int = AccountApi.MAX_BIO

        @JsStatic
        val MAX_DISPLAY_NAME: Int = AccountApi.MAX_DISPLAY_NAME

        /** Whether [value] can be a handle: 3 to 32 of `a-z`, `0-9` and `_`. */
        @JsStatic
        fun isHandle(value: String): Boolean = AccountApi.isHandle(value)

        /**
         * Changes the profile. [changes] holds the new values of `handle`, `displayName`, `bio` and
         * `pronouns`; fields left out stay as they are. Resolves to all four.
         */
        @JsStatic
        fun updateProfile(changes: dynamic, signal: AbortSignal? = null): Promise<dynamic> =
            scope.abortablePromise(signal) { toPlain(ProfileDetails.serializer(), api.updateProfile(fromPlain(ProfileChanges.serializer(), changes))) }

        /** Whether nobody uses [handle] yet. */
        @JsStatic
        fun handleAvailable(handle: String, signal: AbortSignal? = null): Promise<Boolean> =
            scope.abortablePromise(signal) { api.handleAvailable(handle) }

        /** Resolves to `{ languages, general, maxLength }`. */
        @JsStatic
        fun pronounSuggestions(signal: AbortSignal? = null): Promise<dynamic> =
            scope.abortablePromise(signal) { toPlain(PronounSuggestions.serializer(), api.pronounSuggestions()) }

        /**
         * A new profile picture: a square PNG of up to 512 pixels, as a `Blob`, `ArrayBuffer` or
         * `Uint8Array`. Resolves to its URL.
         */
        @JsStatic
        fun uploadAvatar(png: dynamic, signal: AbortSignal? = null): Promise<String> =
            scope.abortablePromise(signal) { api.uploadAvatar(bytesOf(png)) }

        /** Earlier profile pictures, newest first. Resolves to `{ id, avatarUrl }[]`. */
        @JsStatic
        fun recentAvatars(signal: AbortSignal? = null): Promise<dynamic> =
            scope.abortablePromise(signal) { toPlain(ListSerializer(RecentAvatar.serializer()), api.recentAvatars()) }

        /** Uses an earlier picture again. Resolves to its URL. */
        @JsStatic
        fun selectRecentAvatar(id: String, signal: AbortSignal? = null): Promise<String> =
            scope.abortablePromise(signal) { api.useRecentAvatar(id) }

        /** Deletes an earlier picture. */
        @JsStatic
        fun deleteRecentAvatar(id: String, signal: AbortSignal? = null): Promise<Unit> =
            scope.abortablePromise(signal) { api.deleteRecentAvatar(id) }

        /**
         * A new banner: an image or GIF of at most `MAX_BANNER_BYTES`, as a `Blob`, `ArrayBuffer` or
         * `Uint8Array`. [crop] is the part to show, `{ x, y, width, height }` as fractions of its
         * size. [mimeType] defaults to the `Blob`'s. Resolves to its URL.
         */
        @JsStatic
        fun uploadBanner(image: dynamic, crop: dynamic, mimeType: String? = null, signal: AbortSignal? = null): Promise<String> =
            scope.abortablePromise(signal) { api.uploadBanner(bytesOf(image), bannerType(image, mimeType), fromPlain(BannerCrop.serializer(), crop)) }

        /** Uses a GIF from `GifsApi.search` as the banner, by its token. Resolves to its URL. */
        @JsStatic
        fun setBannerGif(token: String, crop: dynamic, signal: AbortSignal? = null): Promise<String> =
            scope.abortablePromise(signal) { api.setBannerGif(token, fromPlain(BannerCrop.serializer(), crop)) }

        /** Removes the banner. */
        @JsStatic
        fun removeBanner(signal: AbortSignal? = null): Promise<Unit> =
            scope.abortablePromise(signal) { api.removeBanner() }

        /**
         * Everything the server has about the account, as a ZIP. Resolves to `{ fileName, bytes }`,
         * bytes being a `Uint8Array`.
         */
        @JsStatic
        fun exportData(signal: AbortSignal? = null): Promise<dynamic> =
            scope.abortablePromise(signal) { api.exportData().let { plainObject("fileName" to it.fileName, "bytes" to uint8Array(it.bytes)) } }

        /** Deletes the account for good. [handle] must be the account's own, as a confirmation. */
        @JsStatic
        fun deleteAccount(handle: String): Promise<Unit> =
            scope.abortablePromise(null) { api.deleteAccount(handle) }
    }
}

private fun bannerType(image: dynamic, mimeType: String?): String =
    mimeType ?: (image.type as? String)?.ifEmpty { null } ?: "application/octet-stream"
