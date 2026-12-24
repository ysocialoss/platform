package cc.ysocial.shared.network

import io.ktor.http.encodeURLParameter
import io.ktor.http.encodeURLPathPart

/**
 * Media URLs from the API, such as `avatarUrl`: uploads are paths on the API (`/api/avatars/…`),
 * sign-in provider pictures are absolute. Resolves both to a URL a client can load, and refuses
 * anything else (other schemes, protocol-relative `//host` URLs, or relative paths).
 */
object MediaUrl {
    fun resolve(baseUrl: String, url: String?): String? {
        val value = url?.trim()
        if (value.isNullOrEmpty()) return null
        return when {
            value.startsWith("https://", ignoreCase = true) || value.startsWith("http://", ignoreCase = true) -> value
            value.startsWith("/") && !value.startsWith("//") -> baseUrl.trimEnd('/') + value
            else -> null
        }
    }

    private val klipyHost = Regex("^static\\d*\\.klipy\\.com$")

    /**
     * A GIF's URL as clients load it: Klipy media goes through the API's proxy
     * (`/api/gifs/media`), so the provider doesn't see who's viewing. Other https URLs are kept.
     */
    fun gif(baseUrl: String, url: String?): String? {
        val value = url?.trim()?.takeIf { it.startsWith("https://", ignoreCase = true) } ?: return null
        val host = value.removePrefix("https://").removePrefix("HTTPS://").substringBefore('/').substringBefore('?').substringBefore('#')
        if (!klipyHost.matches(host.lowercase())) return value
        return baseUrl.trimEnd('/') + "/api/gifs/media?u=" + value.encodeURLParameter()
    }

    /** An image attached to a post, by its id. */
    fun postImage(baseUrl: String, imageId: String): String =
        api(baseUrl, "post-images/${imageId.encodeURLPathPart()}")

    /** The sizes, in pixels, the API serves song covers in. */
    val songCoverSizes: List<Int> = listOf(56, 120, 250, 500)

    /**
     * A song's cover, at the smallest served size that is at least [size] pixels (or the largest),
     * or null when the song has none.
     */
    fun songCover(baseUrl: String, coverMd5: String?, size: Int = 250): String? {
        val hash = coverMd5?.takeIf { it.isNotBlank() } ?: return null
        val served = songCoverSizes.firstOrNull { it >= size } ?: songCoverSizes.last()
        return api(baseUrl, "songs/covers/${hash.encodeURLPathPart()}?size=$served")
    }

    /** A song's 30 second audio preview; only for songs that have one. Supports range requests. */
    fun songPreview(baseUrl: String, songId: Long): String = api(baseUrl, "songs/$songId/preview")

    /** The image of a post's link preview card. */
    fun linkPreviewImage(baseUrl: String, postId: String, imageKey: String): String =
        api(baseUrl, "posts/${postId.encodeURLPathPart()}/link-preview-image/${imageKey.encodeURLPathPart()}")

    /** The site icon of a link in a post. */
    fun linkPreviewIcon(baseUrl: String, postId: String, iconKey: String): String =
        api(baseUrl, "posts/${postId.encodeURLPathPart()}/link-preview-icon/${iconKey.encodeURLPathPart()}")

    /** An uploaded profile picture, by its file name. The API sends these as paths, see [resolve]. */
    fun avatar(baseUrl: String, file: String): String = api(baseUrl, "avatars/${file.encodeURLPathPart()}")

    /** An uploaded profile banner, by its file name. */
    fun banner(baseUrl: String, file: String): String = api(baseUrl, "banners/${file.encodeURLPathPart()}")

    /** A voice message or audio file, by its file name. Supports range requests. */
    fun voice(baseUrl: String, file: String): String = api(baseUrl, "voices/${file.encodeURLPathPart()}")

    /** The icon of a profile badge, a one-colour mask, by its `icon` name. */
    fun badgeIcon(baseUrl: String, icon: String): String = api(baseUrl, "profiles/badge-icons/${icon.encodeURLPathPart()}")

    /** The site icon of a verified [domain]. */
    fun domainIcon(baseUrl: String, domain: String): String = api(baseUrl, "domains/icon/${domain.encodeURLPathPart()}")

    /** An event's cover or an image in its texts. */
    fun eventAsset(baseUrl: String, slug: String, id: String): String =
        api(baseUrl, "events/${slug.encodeURLPathPart()}/assets/${id.encodeURLPathPart()}")

    /** An image in an event entry. */
    fun eventImage(baseUrl: String, slug: String, id: String): String =
        api(baseUrl, "events/${slug.encodeURLPathPart()}/images/${id.encodeURLPathPart()}")

    /** The 1200 × 630 PNG card shown when a post is linked elsewhere. */
    fun postCard(baseUrl: String, postId: String): String = api(baseUrl, "og/posts/${postId.encodeURLPathPart()}.png")

    /** The 1200 × 630 PNG card shown when a profile is linked elsewhere. */
    fun profileCard(baseUrl: String, handle: String): String =
        api(baseUrl, "og/profiles/${handle.encodeURLPathPart()}.png")

    /** The 1200 × 630 PNG card shown when an event is linked elsewhere. */
    fun eventCard(baseUrl: String, slug: String): String = api(baseUrl, "og/events/${slug.encodeURLPathPart()}.png")

    /** The page with a post's Open Graph tags, for link preview crawlers. */
    fun postMeta(baseUrl: String, postId: String): String = api(baseUrl, "og/posts/${postId.encodeURLPathPart()}")

    /** The page with a profile's Open Graph tags, for link preview crawlers. */
    fun profileMeta(baseUrl: String, handle: String): String = api(baseUrl, "og/profiles/${handle.encodeURLPathPart()}")

    /** The page with an event's Open Graph tags, for link preview crawlers. */
    fun eventMeta(baseUrl: String, slug: String): String = api(baseUrl, "og/events/${slug.encodeURLPathPart()}")

    /** An image attached to a post, for staff: hidden posts' too. */
    fun adminPostImage(baseUrl: String, imageId: String): String =
        api(baseUrl, "admin/post-images/${imageId.encodeURLPathPart()}")

    /** An upload the NSFW check rejected, for staff. */
    fun adminFlagImage(baseUrl: String, flagId: String): String =
        api(baseUrl, "admin/flags/${flagId.encodeURLPathPart()}/image")

    /** An event's cover or an image in its texts, for staff: drafts' too. */
    fun adminEventAsset(baseUrl: String, eventId: String, id: String): String =
        api(baseUrl, "admin/features/events/${eventId.encodeURLPathPart()}/assets/${id.encodeURLPathPart()}")

    /** An image in an event entry, for staff: entries nobody approved too. */
    fun adminEventImage(baseUrl: String, eventId: String, submissionId: String, id: String): String =
        api(
            baseUrl,
            "admin/features/events/${eventId.encodeURLPathPart()}/submissions/${submissionId.encodeURLPathPart()}" +
                "/images/${id.encodeURLPathPart()}",
        )

    private fun api(baseUrl: String, path: String) = baseUrl.trimEnd('/') + "/api/" + path
}
