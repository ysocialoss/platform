package cc.ysocial.shared.api

import cc.ysocial.shared.contract.BannerCrop
import kotlin.js.JsName
import kotlin.js.JsStatic
import kotlin.js.Promise
import kotlinx.coroutines.MainScope
import web.abort.AbortSignal

/**
 * [AccountApi]'s banner requests for JS/TypeScript, talking to the API at the page's own origin.
 * Every method resolves to the banner's URL; errors and aborts behave like `AuthApi` (see
 * `WebInterop.kt`). [crop] is a plain `{ x, y, width, height }` object (`BannerCrop`).
 */
@JsExport
@JsName("AccountApi")
class AccountApiJs private constructor() {
    companion object {
        private val scope = MainScope()
        private val api = AccountApi(webClient())

        /** Uploads a `Blob` or `File` with its crop and resolves to the new banner's URL. */
        @JsStatic
        fun uploadBanner(image: dynamic, crop: dynamic, signal: AbortSignal? = null): Promise<String> =
            scope.abortablePromise(signal) {
                val mimeType = (image.type as? String).orEmpty().ifEmpty { "image/png" }
                api.uploadBanner(bytesOf(image), mimeType, bannerCrop(crop))
            }

        /** Selects a Klipy GIF by its token and resolves to the banner's URL. */
        @JsStatic
        fun setBannerGif(token: String, crop: dynamic, signal: AbortSignal? = null): Promise<String> =
            scope.abortablePromise(signal) { api.setBannerGif(token, bannerCrop(crop)) }

        /** Selects a built-in banner by its `name` from `defaultBannerNames()`. */
        @JsStatic
        fun setDefaultBanner(name: String, signal: AbortSignal? = null): Promise<String> =
            scope.abortablePromise(signal) { api.setDefaultBanner(name) }

        /** Removes a custom banner and resolves to the URL of the default banner shown instead. */
        @JsStatic
        fun removeBanner(signal: AbortSignal? = null): Promise<String> =
            scope.abortablePromise(signal) { api.removeBanner() }
    }
}

private fun bannerCrop(value: dynamic): BannerCrop =
    fromPlain(BannerCrop.serializer(), value)
