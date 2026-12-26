package cc.ysocial.shared.api.admin

import cc.ysocial.shared.api.LiveEvent
import cc.ysocial.shared.api.liveEvents
import cc.ysocial.shared.contract.AdminBadgeUpdate
import cc.ysocial.shared.contract.AdminGround
import cc.ysocial.shared.contract.AdminRole
import cc.ysocial.shared.contract.AdminUser
import cc.ysocial.shared.contract.AdminUserDetail
import cc.ysocial.shared.contract.AdminUserPage
import cc.ysocial.shared.contract.AdminUserProfile
import cc.ysocial.shared.contract.AdminUserRole
import cc.ysocial.shared.contract.AdminWaitlistPage
import cc.ysocial.shared.contract.BadgeOptions
import cc.ysocial.shared.contract.BannerCrop
import cc.ysocial.shared.contract.ProfileBadge
import cc.ysocial.shared.network.HttpClientFactory
import cc.ysocial.shared.network.ReconnectPolicy
import cc.ysocial.shared.network.decode
import io.ktor.client.HttpClient
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.parameter
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.content.ByteArrayContent
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Accounts, for staff. Only admins may change them; reading works for moderators too. */
class AdminUsersApi(private val client: HttpClient, private val reconnect: ReconnectPolicy = ReconnectPolicy()) {

    /** `GET /api/admin/users`, newest first. [query] matches handles and names, [page] counts from 1. */
    suspend fun users(query: String = "", page: Int = 1): AdminUserPage =
        client.load("users") { search(query, page) }.decode()

    /** `GET /api/admin/user/:id`. Fails with `ApiError(404, "user_not_found")`. */
    suspend fun user(id: String): AdminUserDetail = client.load("user/${id.segment}").decode()

    /** `PATCH /api/admin/users/:id/account`: bans an account, which sees [reason]. */
    suspend fun ban(id: String, reason: String, ground: AdminGround) = account(id, AccountRequest("ban", reason, ground))

    /** `PATCH /api/admin/users/:id/account`: lifts a ban. */
    suspend fun unban(id: String) = account(id, AccountRequest("unban"))

    /** `PATCH /api/admin/users/:id/account`: deletes an account with its posts, for good. */
    suspend fun remove(id: String) = account(id, AccountRequest("remove"))

    /** `PATCH /api/admin/users/:id/invites`. A null [allowance] follows the default again. */
    suspend fun setInviteAllowance(id: String, allowance: Int?) {
        client.patch("api/admin/users/${id.segment}/invites") {
            // Built by hand: the client's own Json leaves nulls out, and here null means something.
            json(buildJsonObject { put("allowance", allowance) })
        }
    }

    /**
     * `PATCH /api/admin/users/:id/profile`. Everything but [ProfileChange.Pronouns] needs a [ground].
     * Fails with `ApiError(409, "Handle is already taken")` or `ApiError(409, "reserved_username")`.
     */
    suspend fun updateProfile(id: String, change: ProfileChange, ground: AdminGround? = null): AdminUser =
        client.patch("api/admin/users/${id.segment}/profile") {
            json(ProfileRequest(change.action, change.value, ground))
        }.decode()

    /** `PUT /api/admin/users/:id/profile/avatar`: a PNG. Returns the new picture's path on the API. */
    suspend fun replaceAvatar(id: String, image: ByteArray, contentType: String): String =
        replaceImage(id, "avatar", image, contentType, null)

    /** `PUT /api/admin/users/:id/profile/banner`, showing the part [crop] of it. Returns its path on the API. */
    suspend fun replaceBanner(id: String, image: ByteArray, contentType: String, crop: BannerCrop?): String =
        replaceImage(id, "banner", image, contentType, crop)

    /** `PATCH /api/admin/users/profiles`: gives up to 25 accounts the same name. Returns the changed ones. */
    suspend fun setNames(ids: List<String>, name: String): List<AdminUserProfile> = updateProfiles(ids, "changeName", name)

    /** `PATCH /api/admin/users/profiles`: gives up to 25 accounts the same bio. Returns the changed ones. */
    suspend fun setBios(ids: List<String>, bio: String): List<AdminUserProfile> = updateProfiles(ids, "changeBio", bio)

    /** `PATCH /api/admin/users/roles`, for up to 25 accounts. Fails with `own_role_protected` for the viewer's own. */
    suspend fun setRoles(ids: List<String>, role: AdminRole): List<AdminUserRole> =
        client.patch("api/admin/users/roles") { json(RolesRequest(ids, role)) }.decode<RolesResponse>().users

    /** `GET /api/admin/badge-options` */
    suspend fun badgeOptions(): BadgeOptions = client.load("badge-options").decode()

    /**
     * `PATCH /api/admin/users/:id/badges`. Only [ProfileBadge.Key.EventWinner] may have a [tooltip] of
     * its own. Returns all badges of the account. Fails with `badge_limit_reached`.
     */
    suspend fun addBadge(id: String, key: ProfileBadge.Key, tooltip: String? = null): List<ProfileBadge> =
        badges(id, BadgeRequest("add", key = key, tooltip = tooltip))

    /** `PATCH /api/admin/users/:id/badges`. Returns the remaining badges. */
    suspend fun removeBadge(id: String, badgeId: String): List<ProfileBadge> = badges(id, BadgeRequest("remove", id = badgeId))

    /** `PATCH /api/admin/users/badges`: gives a badge to up to 25 accounts. */
    suspend fun addBadges(ids: List<String>, key: ProfileBadge.Key, tooltip: String? = null): AdminBadgeUpdate =
        badges(BadgesRequest(ids, "add", key, tooltip))

    /** `PATCH /api/admin/users/badges`: takes a badge from up to 25 accounts. */
    suspend fun removeBadges(ids: List<String>, key: ProfileBadge.Key): AdminBadgeUpdate =
        badges(BadgesRequest(ids, "remove", key))

    /** `GET /api/admin/waitlist`, longest waiting first. [page] counts from 1. */
    suspend fun waitlist(query: String = "", page: Int = 1): AdminWaitlistPage =
        client.load("waitlist") { search(query, page) }.decode()

    /**
     * `GET /api/admin/waitlist/live` (server-sent events). Load the waitlist again on
     * [LiveEvent.Connected], [LiveEvent.Waitlist] and [LiveEvent.Resync]. Fails once the session ends.
     */
    fun waitlistEvents(): Flow<LiveEvent> =
        client.liveEvents("api/admin/waitlist/live", reconnect) { it.status == 401 || it.status == 403 }

    /** `POST /api/admin/waitlist/:id/approve`. Fails with `ApiError(409, "account_banned")`. */
    suspend fun approve(id: String) {
        client.post("api/admin/waitlist/${id.segment}/approve")
    }

    private fun HttpRequestBuilder.search(query: String, page: Int) {
        parameter("q", query)
        parameter("page", page)
    }

    private suspend fun account(id: String, request: AccountRequest) {
        client.patch("api/admin/users/${id.segment}/account") { json(request) }
    }

    private suspend fun replaceImage(id: String, kind: String, image: ByteArray, contentType: String, crop: BannerCrop?): String =
        client.put("api/admin/users/${id.segment}/profile/$kind") {
            crop?.let { parameter("crop", HttpClientFactory.json.encodeToString(BannerCrop.serializer(), it)) }
            setBody(ByteArrayContent(image, ContentType.parse(contentType)))
        }.decode<ImageResponse>().url

    private suspend fun updateProfiles(ids: List<String>, action: String, value: String): List<AdminUserProfile> =
        client.patch("api/admin/users/profiles") { json(ProfilesRequest(ids, action, value)) }.decode<ProfilesResponse>().users

    private suspend fun badges(id: String, request: BadgeRequest): List<ProfileBadge> =
        client.patch("api/admin/users/${id.segment}/badges") { json(request) }.decode<BadgesResponse>().badges

    private suspend fun badges(request: BadgesRequest): AdminBadgeUpdate =
        client.patch("api/admin/users/badges") { json(request) }.decode()

    /** A change to someone's profile. */
    sealed class ProfileChange(internal val action: String, internal val value: String? = null) {
        data object ClearBio : ProfileChange("clearBio")
        data object ClearAvatar : ProfileChange("clearAvatar")
        data object ClearBanner : ProfileChange("clearBanner")
        class Username(handle: String) : ProfileChange("changeUsername", handle)
        class Name(name: String) : ProfileChange("changeName", name)
        class Bio(bio: String) : ProfileChange("changeBio", bio)
        class Pronouns(pronouns: String) : ProfileChange("changePronouns", pronouns)
    }

    @Serializable
    private data class AccountRequest(val action: String, val reason: String? = null, val ground: AdminGround? = null)

    @Serializable
    private data class ProfileRequest(val action: String, val value: String?, val ground: AdminGround?)

    @Serializable
    private data class ProfilesRequest(val ids: List<String>, val action: String, val value: String)

    @Serializable
    private data class ProfilesResponse(val users: List<AdminUserProfile>)

    @Serializable
    private data class RolesRequest(val ids: List<String>, val role: AdminRole)

    @Serializable
    private data class RolesResponse(val users: List<AdminUserRole>)

    @Serializable
    private data class BadgeRequest(
        val action: String,
        val id: String? = null,
        val key: ProfileBadge.Key? = null,
        val tooltip: String? = null,
    )

    @Serializable
    private data class BadgesRequest(
        val ids: List<String>,
        val action: String,
        val key: ProfileBadge.Key,
        val tooltip: String? = null,
    )

    @Serializable
    private data class BadgesResponse(val badges: List<ProfileBadge>)

    @Serializable
    private data class ImageResponse(val url: String)
}
