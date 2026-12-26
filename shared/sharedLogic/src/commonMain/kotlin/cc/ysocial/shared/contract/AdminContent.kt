package cc.ysocial.shared.contract

import kotlinx.serialization.Serializable

@Serializable
data class AdminPostGif(val url: String, val title: String = "") {
    init {
        require(url.startsWith("https://") || url.startsWith("http://") || url == EASTER_EGG) {
            "AdminPostGif.url must be a web address, was '$url'"
        }
    }
}

private const val EASTER_EGG = "/easter-egg.gif"

@Serializable
data class AdminPostSong(val id: Long, val title: String, val artist: String, val coverMd5: String? = null)

/** A post or reply in staff lists. [author] is a handle starting with `@`. */
@Serializable
data class AdminPost(
    val id: String,
    val authorId: String,
    val author: String,
    val content: String = "",
    /** `Post` or `Reply`. */
    val kind: String,
    /** ISO 8601. */
    val time: String,
    val gif: AdminPostGif? = null,
    val song: AdminPostSong? = null,
    val imageIds: List<String> = emptyList(),
    val voiceUrl: String? = null,
    /** `voice` for a recording, `audio` for an uploaded file. */
    val voiceKind: String? = null,
    val voiceName: String? = null,
    val hasPoll: Boolean = false,
    val hiddenAt: String? = null,
) {
    init {
        requireVoicePath(voiceUrl)
    }
}

/** Response of `GET /api/admin/posts`. */
@Serializable
data class AdminPostPage(
    val posts: List<AdminPost> = emptyList(),
    val hasNextPage: Boolean = false,
    val canModerate: Boolean = false,
    val canSetVisibility: Boolean = false,
)

/** Response of `GET /api/admin/post/:id`: an [AdminPost] with what it belongs to. */
@Serializable
data class AdminPostDetail(
    val kind: String = "post",
    /** `Post` or `Reply`. */
    val type: String,
    val id: String,
    val authorId: String,
    val author: String,
    val content: String = "",
    val time: String,
    val gif: AdminPostGif? = null,
    val song: AdminPostSong? = null,
    val imageIds: List<String> = emptyList(),
    val voiceUrl: String? = null,
    val voiceKind: String? = null,
    val voiceName: String? = null,
    val hasPoll: Boolean = false,
    val pollTitle: String? = null,
    val hiddenAt: String? = null,
    val parentId: String? = null,
    val quotedPostId: String? = null,
    val canRemove: Boolean = false,
    val canSetVisibility: Boolean = false,
) {
    init {
        requireVoicePath(voiceUrl)
    }
}

/** What to list. Null leaves a filter at the server's default. */
@Serializable
data class AdminPostQuery(
    val q: String? = null,
    /** `all`, `post` or `reply`. */
    val type: String? = null,
    val author: String? = null,
    val authorId: String? = null,
    /** `all`, `1d`, `7d` or `30d`. */
    val period: String? = null,
    /** `newest`, `oldest`, `author_asc` or `author_desc`. */
    val sort: String? = null,
    val page: Int = 1,
)

/** An upload the NSFW check rejected. */
@Serializable
data class ImageFlag(
    val id: String,
    val uploaderId: String,
    val handle: String,
    val filename: String? = null,
    /** In percent. */
    val confidence: Double? = null,
    val createdAt: String,
)

/** Response of `GET /api/admin/flags`. */
@Serializable
data class ImageFlagPage(
    val flags: List<ImageFlag> = emptyList(),
    val hasNextPage: Boolean = false,
    val canRemove: Boolean = false,
)

private fun requireVoicePath(url: String?) =
    require(url == null || url.startsWith("/api/voices/")) { "voiceUrl must be a path on the API, was '$url'" }
