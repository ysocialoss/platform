package cc.ysocial.shared.api.admin

import cc.ysocial.shared.contract.AdminGround
import cc.ysocial.shared.contract.AdminPostDetail
import cc.ysocial.shared.contract.AdminPostPage
import cc.ysocial.shared.contract.AdminPostQuery
import cc.ysocial.shared.contract.ImageFlagPage
import cc.ysocial.shared.contract.SuspectedIncident
import cc.ysocial.shared.network.decode
import io.ktor.client.HttpClient
import io.ktor.client.request.delete
import io.ktor.client.request.parameter
import io.ktor.client.request.patch
import io.ktor.client.request.post
import kotlinx.serialization.Serializable

/**
 * Posts and flagged uploads, for staff. Moderators may read, hide and unhide; the rest is for admins.
 * Images load from `MediaUrl.adminPostImage` and `MediaUrl.adminFlagImage`.
 */
class AdminContentApi(private val client: HttpClient) {

    /** `GET /api/admin/posts` */
    suspend fun posts(query: AdminPostQuery = AdminPostQuery()): AdminPostPage = client.load("posts") {
        parameter("q", query.q)
        parameter("type", query.type)
        parameter("author", query.author)
        parameter("authorId", query.authorId)
        parameter("period", query.period)
        parameter("sort", query.sort)
        parameter("page", query.page)
    }.decode()

    /** `GET /api/admin/post/:id`. Fails with `ApiError(404, "post_not_found")`. */
    suspend fun post(id: String): AdminPostDetail = client.load("post/${id.segment}").decode()

    /** `PATCH /api/admin/posts/:id`: replaces a post's text. Fails with `ApiError(400, "invalid_content")`. */
    suspend fun edit(id: String, content: String, ground: AdminGround) {
        client.patch(path(id)) { json(EditRequest(content, ground)) }
    }

    /** `PATCH /api/admin/posts/:id/visibility`: only staff and the author still see it. */
    suspend fun hide(id: String, ground: AdminGround) = setHidden(id, VisibilityRequest(true, ground))

    /** `PATCH /api/admin/posts/:id/visibility`: undoes [hide]. */
    suspend fun unhide(id: String) = setHidden(id, VisibilityRequest(false))

    /** `DELETE /api/admin/posts/:id`: deletes a post and its replies, for good. */
    suspend fun remove(id: String, ground: AdminGround) {
        client.delete(path(id)) { json(GroundRequest(ground)) }
    }

    /**
     * `POST /api/admin/posts/:id/attachments/images/:imageId`: a JPEG, PNG or WebP in place of the image
     * [replacing], or in addition without one. Fails with `post_image_limit` or `post_image_rejected`.
     */
    suspend fun uploadImage(id: String, image: ByteArray, fileName: String? = null, replacing: String? = null) {
        client.post(attachments(id, "images", replacing)) { imageUpload(image, fileName) }
    }

    /**
     * `DELETE /api/admin/posts/:id/attachments/:kind/:imageId`. [imageId] picks one of the
     * [Attachment.Images]. Fails with `ApiError(409, "attachment_required")` if nothing would be left.
     */
    suspend fun removeAttachment(id: String, kind: Attachment, ground: AdminGround, imageId: String? = null) {
        client.delete(attachments(id, kind.id, imageId)) { json(GroundRequest(ground)) }
    }

    /** `GET /api/admin/flags`: uploads the NSFW check rejected lately. [page] counts from 1. */
    suspend fun flags(page: Int = 1): ImageFlagPage = client.load("flags") { parameter("page", page) }.decode()

    /** `DELETE /api/admin/flags/:id`: drops a flag with its image. */
    suspend fun removeFlag(id: String) {
        client.delete("api/admin/flags/${id.segment}")
    }

    /** `POST /api/admin/safety/flags/:id/suspected-csam`: turns a flag into a safety incident. */
    suspend fun reportSuspectedAbuse(flagId: String): SuspectedIncident =
        client.post("api/admin/safety/flags/${flagId.segment}/suspected-csam").decode()

    private suspend fun setHidden(id: String, request: VisibilityRequest) {
        client.patch("${path(id)}/visibility") { json(request) }
    }

    private fun path(id: String) = "api/admin/posts/${id.segment}"

    private fun attachments(id: String, kind: String, imageId: String?) =
        "${path(id)}/attachments/$kind" + imageId?.let { "/${it.segment}" }.orEmpty()

    /** What can be taken off a post. */
    enum class Attachment(val id: String) { Gif("gif"), Voice("voice"), Song("song"), Images("images"), All("all") }

    @Serializable
    private data class EditRequest(val content: String, val ground: AdminGround)

    @Serializable
    private data class VisibilityRequest(val hidden: Boolean, val ground: AdminGround? = null)

    @Serializable
    private data class GroundRequest(val ground: AdminGround)
}
