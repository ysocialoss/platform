package cc.ysocial.shared.contract

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** What an account may do. Admins and moderators are staff. */
@Serializable
enum class AdminRole {
    @SerialName("admin") Admin,
    @SerialName("moderator") Moderator,
    @SerialName("user") User,
}

/**
 * Why staff acted on content or an account; its owner receives it as the statement of reasons.
 * [ref] is a clause of the terms like `"5.2"`, or a [LegalCategory] id. [facts] must not be blank.
 */
@Serializable
data class AdminGround(val type: Type, val ref: String, val facts: String) {
    @Serializable
    enum class Type {
        @SerialName("terms") Terms,
        @SerialName("illegal") Illegal,
    }
}

/** An account in the overview and the waitlist. [handle] starts with `@`. */
@Serializable
data class AdminUserSummary(
    val id: String,
    val name: String,
    val handle: String,
    /** ISO 8601. */
    val joined: String,
    val avatarUrl: String? = null,
)

/** What the sign-in provider holds against an account; null while there's nothing. */
@Serializable
data class CnsStatus(
    val status: String,
    val restrictions: List<String> = emptyList(),
    val reasonCode: String? = null,
    val automated: Boolean = false,
    val since: String? = null,
    val expiresAt: String? = null,
)

/** An account in the user list. */
@Serializable
data class AdminUser(
    val id: String,
    val name: String,
    val handle: String,
    val joined: String,
    val avatarUrl: String? = null,
    val bio: String = "",
    val pronouns: String = "",
    val role: AdminRole,
    val badges: List<ProfileBadge> = emptyList(),
    val github: GithubAccount? = null,
    val canEditRole: Boolean = false,
    val cnsStatus: CnsStatus? = null,
    val bannedAt: String? = null,
    val banReason: String? = null,
    val canModerateAccount: Boolean = false,
)

/** Response of `GET /api/admin/users`. */
@Serializable
data class AdminUserPage(
    val users: List<AdminUser> = emptyList(),
    val hasNextPage: Boolean = false,
    val canEditProfiles: Boolean = false,
    val canEditBadges: Boolean = false,
)

/** Someone's invites. [override] is their own allowance; null follows the default. */
@Serializable
data class AdminUserInvites(
    val allowance: Int = 0,
    val override: Int? = null,
    val used: Int = 0,
    val remaining: Int = 0,
    val invitedBy: Inviter? = null,
) {
    @Serializable
    data class Inviter(val id: String, val handle: String)
}

/** Response of `GET /api/admin/user/:id`. */
@Serializable
data class AdminUserDetail(
    val kind: String = "user",
    val id: String,
    val name: String,
    val handle: String,
    val joined: String,
    val avatarUrl: String? = null,
    val bannerUrl: String? = null,
    val bannerCrop: BannerCrop? = null,
    val bio: String = "",
    val pronouns: String = "",
    val role: AdminRole,
    val badges: List<ProfileBadge> = emptyList(),
    val github: GithubAccount? = null,
    val cnsStatus: CnsStatus? = null,
    val bannedAt: String? = null,
    val banReason: String? = null,
    val followerCount: Int = 0,
    val followingCount: Int = 0,
    /** `#rrggbb` */
    val colour: String,
    val updatedAt: String,
    val invites: AdminUserInvites? = null,
    val canEditProfile: Boolean = false,
    val canEditBadges: Boolean = false,
    val canEditInvites: Boolean = false,
    val canModerateAccount: Boolean = false,
) {
    init {
        require(COLOUR.matches(colour)) { "AdminUserDetail.colour must be #rrggbb, was '$colour'" }
    }
}

private val COLOUR = Regex("^#[0-9a-fA-F]{6}$")

/** Response of `GET /api/admin/waitlist`. */
@Serializable
data class AdminWaitlistPage(
    val users: List<AdminUserSummary> = emptyList(),
    val hasNextPage: Boolean = false,
    val canApprove: Boolean = false,
)

/** A badge that can be given. */
@Serializable
data class BadgePreset(
    val key: ProfileBadge.Key,
    val label: String,
    val tooltip: String = "",
    val rare: Boolean = false,
)

/** Response of `GET /api/admin/badge-options`. */
@Serializable
data class BadgeOptions(val presets: List<BadgePreset> = emptyList())

/** The badges of an account after a change. */
@Serializable
data class AdminUserBadges(val id: String, val badges: List<ProfileBadge> = emptyList())

/** The accounts a bulk change of badges changed. [skipped] ones have too many badges already. */
@Serializable
data class AdminBadgeUpdate(val users: List<AdminUserBadges> = emptyList(), val skipped: Int = 0)

/** An account after a bulk change of names or bios. */
@Serializable
data class AdminUserProfile(val id: String, val name: String, val bio: String = "")

/** An account after a change of roles. */
@Serializable
data class AdminUserRole(val id: String, val role: AdminRole)
