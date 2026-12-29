package cc.ysocial.shared.api

import cc.ysocial.shared.contract.BannerCrop
import cc.ysocial.shared.network.HttpClientFactory
import cc.ysocial.shared.network.decode
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeoutConfig
import io.ktor.client.plugins.retry
import io.ktor.client.plugins.timeout
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.prepareGet
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.content.ByteArrayContent
import io.ktor.http.contentType
import io.ktor.http.encodeURLPathPart
import io.ktor.utils.io.readAvailable
import kotlinx.serialization.Serializable

/** The editable text of the viewer's profile. */
@Serializable
data class ProfileDetails(
    val handle: String,
    val displayName: String,
    val bio: String = "",
    val pronouns: String = "",
)

/** A profile picture used before. [id] picks or deletes it. */
@Serializable
data class RecentAvatar(val id: String, val avatarUrl: String)

/** Pronouns to suggest, by language code, with ones for everybody in [general]. */
@Serializable
data class PronounSuggestions(
    val languages: Map<String, List<String>> = emptyMap(),
    val general: List<String> = emptyList(),
    val maxLength: Int = 80,
) {
    /**
     * Up to 12 suggestions for what's typed: the viewer's [language] first when nothing is typed,
     * every language's once something is.
     */
    fun matching(typed: String, language: String): List<String> {
        val query = typed.trim().lowercase()
        val preferred = languages[language].orEmpty() + general
        if (query.isEmpty()) return preferred.distinct().take(MAX_SHOWN)
        return (preferred + languages.values.flatten()).distinct().filter { query in it.lowercase() }.take(MAX_SHOWN)
    }

    private companion object {
        const val MAX_SHOWN = 12
    }
}

@Serializable
data class DataExportFile(val part: Int, val bytes: Long)

@Serializable
data class DataExportDownload(
    val id: String,
    val readyAt: String,
    val expiresAt: String,
    val files: List<DataExportFile> = emptyList(),
)

@Serializable
data class DataExportState(
    val available: Boolean = false,
    val status: String = "none",
    val expectedAt: String? = null,
    val nextRequestAt: String? = null,
    val download: DataExportDownload? = null,
) {
    val isPending: Boolean get() = status == "queued" || status == "running"
    val canRequest: Boolean get() = available && !isPending && nextRequestAt == null
}

/**
 * The viewer's own account: editing the profile, its pictures, the data export and deleting it.
 * Also open to accounts waiting for approval.
 */
class AccountApi(private val client: HttpClient) {

    /**
     * `PATCH /api/profiles/me`. Only fields that differ from [before] are sent. Fails with
     * `ApiError(409, "handle_taken")` or `ApiError(400, "invalid_profile")`.
     */
    suspend fun updateProfile(before: ProfileDetails, after: ProfileDetails): ProfileDetails =
        client.patch("api/profiles/me") {
            contentType(ContentType.Application.Json)
            setBody(
                ProfileChanges(
                    handle = after.handle.takeIf { it != before.handle },
                    displayName = after.displayName.takeIf { it != before.displayName },
                    bio = after.bio.takeIf { it != before.bio },
                    pronouns = after.pronouns.takeIf { it != before.pronouns },
                ),
            )
            timeout { requestTimeoutMillis = WRITE_TIMEOUT_MS }
        }.decode()

    /** `GET /api/profiles/:handle/availability`: whether nobody uses [handle] yet. */
    suspend fun handleAvailable(handle: String): Boolean =
        client.get("api/profiles/${handle.encodeURLPathPart()}/availability").decode<Availability>().available

    /** `GET /api/profiles/pronouns/recommendations`. */
    suspend fun pronounSuggestions(): PronounSuggestions =
        client.get("api/profiles/pronouns/recommendations").decode()

    /** `PUT /api/avatars/me`: the new profile picture, as a square PNG of up to 512 pixels. Returns its URL. */
    suspend fun uploadAvatar(png: ByteArray): String =
        client.put("api/avatars/me") {
            setBody(ByteArrayContent(png, ContentType.Image.PNG))
            timeout { requestTimeoutMillis = UPLOAD_TIMEOUT_MS }
        }.decode<AvatarResponse>().avatarUrl

    /** `GET /api/avatars/recent`: earlier profile pictures, newest first. */
    suspend fun recentAvatars(): List<RecentAvatar> = client.get("api/avatars/recent").decode<RecentAvatars>().avatars

    /** `POST /api/avatars/recent/:id`: uses an earlier picture again. Returns its URL. */
    suspend fun useRecentAvatar(id: String): String =
        client.post("api/avatars/recent/${id.encodeURLPathPart()}").decode<AvatarResponse>().avatarUrl

    /** `DELETE /api/avatars/recent/:id`. */
    suspend fun deleteRecentAvatar(id: String) {
        client.delete("api/avatars/recent/${id.encodeURLPathPart()}")
    }

    /**
     * `PUT /api/banners/me`: an image or GIF of at most [MAX_BANNER_BYTES], and the part of it to
     * show, as fractions of its size. Returns the banner's URL.
     */
    suspend fun uploadBanner(image: ByteArray, mimeType: String, crop: BannerCrop): String =
        client.put("api/banners/me") {
            parameter("crop", HttpClientFactory.json.encodeToString(BannerCrop.serializer(), crop))
            setBody(ByteArrayContent(image, ContentType.parse(mimeType)))
            timeout { requestTimeoutMillis = UPLOAD_TIMEOUT_MS }
        }.decode<BannerResponse>().bannerUrl

    /** `POST /api/banners/gifs`: uses a GIF found with [GifsApi], by its token. Returns the banner's URL. */
    suspend fun setBannerGif(token: String, crop: BannerCrop): String =
        client.post("api/banners/gifs") {
            contentType(ContentType.Application.Json)
            setBody(BannerGif(token, crop))
            timeout { requestTimeoutMillis = WRITE_TIMEOUT_MS }
        }.decode<BannerResponse>().bannerUrl

    /** `DELETE /api/banners/me`. */
    suspend fun removeBanner() {
        client.delete("api/banners/me")
    }

    suspend fun dataExport(): DataExportState = client.get("api/me/exports").decode()

    suspend fun requestDataExport(): DataExportState = client.post("api/me/exports").decode()

    suspend fun deleteDataExport(id: String) {
        client.delete("api/me/exports/${id.encodeURLPathPart()}")
    }

    suspend fun downloadDataExport(id: String, file: DataExportFile, write: suspend (ByteArray) -> Unit) {
        client.prepareGet("api/me/exports/${id.encodeURLPathPart()}/files/${file.part}") {
            retry { noRetry() }
            timeout {
                requestTimeoutMillis = HttpTimeoutConfig.INFINITE_TIMEOUT_MS
                socketTimeoutMillis = UPLOAD_TIMEOUT_MS
            }
        }.execute { response ->
            val body = response.bodyAsChannel()
            val buffer = ByteArray(DOWNLOAD_BUFFER_BYTES)
            var received = 0L
            while (true) {
                val count = body.readAvailable(buffer)
                if (count < 0) break
                if (count == 0) continue
                write(buffer.copyOf(count))
                received += count
            }
            check(received == file.bytes) { "The export ended early" }
        }
    }

    /**
     * `DELETE /api/profiles/me`: deletes the account for good. [handle] must be the account's own,
     * as a confirmation: `ApiError(400, "invalid_confirmation")` otherwise.
     */
    suspend fun deleteAccount(handle: String) {
        client.delete("api/profiles/me") {
            contentType(ContentType.Application.Json)
            setBody(DeleteRequest(handle))
            timeout { requestTimeoutMillis = UPLOAD_TIMEOUT_MS }
        }
    }

    @Serializable
    private data class ProfileChanges(
        val handle: String?,
        val displayName: String?,
        val bio: String?,
        val pronouns: String?,
    )

    @Serializable
    private data class Availability(val available: Boolean)

    @Serializable
    private data class AvatarResponse(val avatarUrl: String)

    @Serializable
    private data class RecentAvatars(val avatars: List<RecentAvatar> = emptyList())

    @Serializable
    private data class BannerResponse(val bannerUrl: String)

    @Serializable
    private data class BannerGif(val token: String, val crop: BannerCrop)

    @Serializable
    private data class DeleteRequest(val handle: String)

    companion object {
        const val MAX_BANNER_BYTES = 10 * 1024 * 1024
        const val MAX_BIO = 160
        const val MAX_DISPLAY_NAME = 32
        private const val WRITE_TIMEOUT_MS = 20_000L
        private const val UPLOAD_TIMEOUT_MS = 60_000L
        private const val DOWNLOAD_BUFFER_BYTES = 64 * 1024
        private val handlePattern = Regex("^[a-z0-9_]{3,32}$")

        fun isHandle(value: String): Boolean = handlePattern.matches(value)
    }
}
