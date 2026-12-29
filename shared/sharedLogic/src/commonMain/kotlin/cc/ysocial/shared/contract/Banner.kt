@file:OptIn(ExperimentalJsExport::class)

package cc.ysocial.shared.contract

import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport

private const val DEFAULT_BANNER_PATH = "/banners/"
private val DEFAULT_BANNER_NAMES = listOf("banner.avif", "banner2.avif", "banner3.avif")

/** Built-in banner file names under `web/public/banners/`, in display order. */
@JsExport
fun defaultBannerNames(): Array<String> = DEFAULT_BANNER_NAMES.toTypedArray()

/** URL the web serves a built-in banner at. */
@JsExport
fun defaultBannerUrl(name: String): String = "$DEFAULT_BANNER_PATH$name"

/** Whether [url] is one of the built-in banners rather than a custom upload or GIF. */
@JsExport
fun isDefaultBannerUrl(url: String?): Boolean =
    url != null && DEFAULT_BANNER_NAMES.any { url == defaultBannerUrl(it) }
