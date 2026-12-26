package cc.ysocial.shared.api.admin

import cc.ysocial.shared.api.LiveEvent
import cc.ysocial.shared.api.abortablePromise
import cc.ysocial.shared.api.admin.AdminUsersApi.ProfileChange
import cc.ysocial.shared.api.bytesOf
import cc.ysocial.shared.api.fromPlain
import cc.ysocial.shared.api.toPlain
import cc.ysocial.shared.api.watch
import cc.ysocial.shared.api.webClient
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
import kotlin.js.JsName
import kotlin.js.JsStatic
import kotlin.js.Promise
import kotlinx.coroutines.MainScope
import kotlinx.serialization.builtins.ListSerializer
import web.abort.AbortSignal

/**
 * [AdminUsersApi] for JS/TypeScript, for the staff dashboard. Results are plain objects in the API's JSON shape.
 * `ground` is `{ type: "terms" | "illegal", ref, facts }`.
 * See `AuthApi` for errors and aborts.
 */
@JsExport
@JsName("AdminUsersApi")
class AdminUsersApiJs private constructor() {
    companion object {
        private val scope = MainScope()
        private val api = AdminUsersApi(webClient())

        /** Resolves to `{ users, hasNextPage, canEditProfiles, canEditBadges }`. */
        @JsStatic
        fun users(query: String, page: Int, signal: AbortSignal? = null): Promise<dynamic> =
            scope.abortablePromise(signal) { toPlain(AdminUserPage.serializer(), api.users(query, page)) }

        /** Resolves to `AdminUserDetail`. */
        @JsStatic
        fun user(id: String, signal: AbortSignal? = null): Promise<dynamic> =
            scope.abortablePromise(signal) { toPlain(AdminUserDetail.serializer(), api.user(id)) }

        /** Bans an account, which sees [reason]. */
        @JsStatic
        fun ban(id: String, reason: String, ground: dynamic): Promise<Unit> =
            scope.abortablePromise(null) { api.ban(id, reason, fromPlain(AdminGround.serializer(), ground)) }

        /** Lifts a ban. */
        @JsStatic
        fun unban(id: String): Promise<Unit> =
            scope.abortablePromise(null) { api.unban(id) }

        /** Deletes an account with its posts, for good. */
        @JsStatic
        fun remove(id: String): Promise<Unit> =
            scope.abortablePromise(null) { api.remove(id) }

        /** `null` follows the default again. */
        @JsStatic
        fun setInviteAllowance(id: String, allowance: Int?): Promise<Unit> =
            scope.abortablePromise(null) { api.setInviteAllowance(id, allowance) }

        /**
         * Everything but `changePronouns` needs a `ground`. [action] is `clearBio`, `clearAvatar`, `clearBanner`, `changeUsername`,
         * `changeName`, `changeBio` or `changePronouns`; the latter four take a [value]. Resolves to `AdminUser`.
         */
        @JsStatic
        fun updateProfile(id: String, action: String, value: String?, ground: dynamic): Promise<dynamic> =
            scope.abortablePromise(null) { toPlain(AdminUser.serializer(), api.updateProfile(id, profileChange(action, value), groundOrNull(ground))) }

        /** Gives several accounts the same name. Resolves to the changed `{ id, name, bio }`. */
        @JsStatic
        fun setNames(ids: Array<String>, name: String): Promise<dynamic> =
            scope.abortablePromise(null) { toPlain(ListSerializer(AdminUserProfile.serializer()), api.setNames(ids.toList(), name)) }

        /** Gives several accounts the same bio. Resolves to the changed `{ id, name, bio }`. */
        @JsStatic
        fun setBios(ids: Array<String>, bio: String): Promise<dynamic> =
            scope.abortablePromise(null) { toPlain(ListSerializer(AdminUserProfile.serializer()), api.setBios(ids.toList(), bio)) }

        /** [role] is `admin`, `moderator` or `user`. Resolves to `{ id, role }[]`. */
        @JsStatic
        fun setRoles(ids: Array<String>, role: String): Promise<dynamic> =
            scope.abortablePromise(null) { toPlain(ListSerializer(AdminUserRole.serializer()), api.setRoles(ids.toList(), fromPlain(AdminRole.serializer(), role))) }

        /** Resolves to `{ presets }`. */
        @JsStatic
        fun badgeOptions(signal: AbortSignal? = null): Promise<dynamic> =
            scope.abortablePromise(signal) { toPlain(BadgeOptions.serializer(), api.badgeOptions()) }

        /** Resolves to all badges of the account. */
        @JsStatic
        fun addBadge(id: String, key: String, tooltip: String? = null): Promise<dynamic> =
            scope.abortablePromise(null) { toPlain(ListSerializer(ProfileBadge.serializer()), api.addBadge(id, badgeKey(key), tooltip)) }

        /** Resolves to the remaining badges. */
        @JsStatic
        fun removeBadge(id: String, badgeId: String): Promise<dynamic> =
            scope.abortablePromise(null) { toPlain(ListSerializer(ProfileBadge.serializer()), api.removeBadge(id, badgeId)) }

        /** Gives a badge to several accounts. Resolves to `{ users, skipped }`. */
        @JsStatic
        fun addBadges(ids: Array<String>, key: String, tooltip: String? = null): Promise<dynamic> =
            scope.abortablePromise(null) { toPlain(AdminBadgeUpdate.serializer(), api.addBadges(ids.toList(), badgeKey(key), tooltip)) }

        /** Takes a badge from several accounts. Resolves to `{ users, skipped }`. */
        @JsStatic
        fun removeBadges(ids: Array<String>, key: String): Promise<dynamic> =
            scope.abortablePromise(null) { toPlain(AdminBadgeUpdate.serializer(), api.removeBadges(ids.toList(), badgeKey(key))) }

        /** Resolves to `{ users, hasNextPage, canApprove }`. */
        @JsStatic
        fun waitlist(query: String, page: Int, signal: AbortSignal? = null): Promise<dynamic> =
            scope.abortablePromise(signal) { toPlain(AdminWaitlistPage.serializer(), api.waitlist(query, page)) }

        /** Lets an account in. */
        @JsStatic
        fun approve(id: String): Promise<Unit> =
            scope.abortablePromise(null) { api.approve(id) }

        /** [image] is a PNG as a `File`, `Blob`, `ArrayBuffer` or `Uint8Array`. Resolves to the new picture's path. */
        @JsStatic
        fun replaceAvatar(id: String, image: dynamic, contentType: String): Promise<String> =
            scope.abortablePromise(null) { api.replaceAvatar(id, bytesOf(image), contentType) }

        /** [crop] is the part to show, `{ x, y, width, height }` from 0 to 1. Resolves to the new banner's path. */
        @JsStatic
        fun replaceBanner(id: String, image: dynamic, contentType: String, crop: dynamic = null): Promise<String> =
            scope.abortablePromise(null) {
                val shown = if (crop == null) null else fromPlain(BannerCrop.serializer(), crop)
                api.replaceBanner(id, bytesOf(image), contentType, shown)
            }

        /**
         * Watches the waitlist until the returned function is called; it reconnects on its own.
         * [onChange] is called whenever the waitlist should be loaded again. [onError] is called when
         * the session ended, which also ends the watch.
         */
        @JsStatic
        fun watchWaitlist(onChange: () -> Unit, onError: ((Throwable) -> Unit)? = null): () -> Unit =
            scope.watch(api.waitlistEvents(), { onChange() }, onError) { event ->
                when (event) {
                    LiveEvent.Connected, LiveEvent.Waitlist, LiveEvent.Resync -> true
                    else -> null
                }
            }
    }
}

private fun groundOrNull(ground: dynamic): AdminGround? =
    if (ground == null) null else fromPlain(AdminGround.serializer(), ground)

private fun badgeKey(key: String) = fromPlain(ProfileBadge.Key.serializer(), key)

private fun profileChange(action: String, value: String?): ProfileChange {
    fun value() = requireNotNull(value) { "$action needs a value" }
    return when (action) {
        "clearBio" -> ProfileChange.ClearBio
        "clearAvatar" -> ProfileChange.ClearAvatar
        "clearBanner" -> ProfileChange.ClearBanner
        "changeUsername" -> ProfileChange.Username(value())
        "changeName" -> ProfileChange.Name(value())
        "changeBio" -> ProfileChange.Bio(value())
        "changePronouns" -> ProfileChange.Pronouns(value())
        else -> throw IllegalArgumentException("Unknown profile change: $action")
    }
}
