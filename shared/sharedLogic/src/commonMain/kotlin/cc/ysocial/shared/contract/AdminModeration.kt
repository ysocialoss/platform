package cc.ysocial.shared.contract

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** What the reported content looked like when it was reported. */
@Serializable
sealed interface ReportSnapshot {
    @Serializable
    @SerialName("post")
    data class Post(
        /** `Post`, `Reply` or `Quote`. */
        val kind: String,
        val authorHandle: String,
        val authorName: String = "",
        val content: String = "",
        val parentId: String? = null,
        val quotedPostId: String? = null,
        val gifUrl: String? = null,
        val songTitle: String? = null,
        val imageIds: List<String> = emptyList(),
        val hasVoice: Boolean = false,
        val pollTitle: String? = null,
        val createdAt: String,
    ) : ReportSnapshot

    @Serializable
    @SerialName("user")
    data class User(
        val handle: String,
        val displayName: String = "",
        val bio: String = "",
        val pronouns: String = "",
        val avatarUrl: String? = null,
        val bannerUrl: String? = null,
    ) : ReportSnapshot

    @Serializable
    @SerialName("message")
    data class Message(val peerHandle: String, val messages: List<Line> = emptyList()) : ReportSnapshot

    /** A message as its reporter sent it along. */
    @Serializable
    data class Line(
        val id: String,
        val senderId: String,
        val senderHandle: String,
        val text: String,
        val createdAt: String,
        val reported: Boolean = false,
    )
}

@Serializable
enum class ReportStatus {
    @SerialName("open") Open,
    @SerialName("resolved") Resolved,
    @SerialName("dismissed") Dismissed,
}

/** A report as staff see it. Times are ISO 8601. */
@Serializable
data class AdminReport(
    val id: String,
    /** Null for reports sent without an account. */
    val reporterId: String? = null,
    val reporterHandle: String = "",
    /** `post`, `user` or `message`. */
    val targetType: String,
    val targetKey: String,
    val targetUserId: String? = null,
    val targetHandle: String = "",
    val reason: ReportReason,
    val details: String = "",
    val snapshot: ReportSnapshot,
    val status: ReportStatus,
    val resolution: String? = null,
    val note: String? = null,
    val resolvedByHandle: String? = null,
    val resolvedAt: String? = null,
    val createdAt: String,
    /** How many open reports there are on the same content. */
    val openOnTarget: Int = 0,
    /** `in_app` or `public`. */
    val channel: String = "in_app",
    val legalGround: String? = null,
    val notifierName: String? = null,
    val notifierEmail: String? = null,
    val goodFaithAt: String? = null,
    val escalatedAt: String? = null,
    val escalationAuthority: String? = null,
    val escalationRef: String? = null,
)

/** Response of `GET /api/admin/reports`. */
@Serializable
data class AdminReportPage(
    val reports: List<AdminReport> = emptyList(),
    val hasNextPage: Boolean = false,
    val canResolve: Boolean = false,
    val canAct: Boolean = false,
)

/** What to list. Null leaves a filter at the server's default. */
@Serializable
data class AdminReportQuery(
    /** `open`, `resolved`, `dismissed` or `all`. */
    val status: String? = null,
    /** `all`, `post`, `user` or `message`. */
    val type: String? = null,
    /** `all` or a [ReportReason] id. */
    val reason: String? = null,
    /** `newest`, `oldest` or `most_reported`. */
    val sort: String? = null,
    val targetUserId: String? = null,
    val page: Int = 1,
)

/** Another report on the same content. */
@Serializable
data class RelatedReport(
    val id: String,
    val reporterHandle: String = "",
    val reporterId: String? = null,
    val reason: ReportReason,
    val details: String = "",
    val status: ReportStatus,
    val createdAt: String,
)

/** What's reported as it is now. */
@Serializable
data class ReportTargetState(
    val exists: Boolean = false,
    val owner: Owner? = null,
    val ownerReports: History = History(),
) {
    @Serializable
    data class Owner(
        val id: String,
        val handle: String,
        val role: AdminRole,
        val bannedAt: String? = null,
        val banReason: String? = null,
    )

    /** How many reports there were on the owner, and how many of them led to something. */
    @Serializable
    data class History(val total: Int = 0, val actioned: Int = 0)
}

/** Response of `GET /api/admin/reports/:id`: an [AdminReport] with everything needed to decide on it. */
@Serializable
data class AdminReportDetail(
    val id: String,
    val reporterId: String? = null,
    val reporterHandle: String = "",
    val targetType: String,
    val targetKey: String,
    val targetUserId: String? = null,
    val targetHandle: String = "",
    val reason: ReportReason,
    val details: String = "",
    val snapshot: ReportSnapshot,
    val status: ReportStatus,
    val resolution: String? = null,
    val note: String? = null,
    val resolvedByHandle: String? = null,
    val resolvedAt: String? = null,
    val createdAt: String,
    val openOnTarget: Int = 0,
    val channel: String = "in_app",
    val legalGround: String? = null,
    val notifierName: String? = null,
    val notifierEmail: String? = null,
    val goodFaithAt: String? = null,
    val escalatedAt: String? = null,
    val escalationAuthority: String? = null,
    val escalationRef: String? = null,
    val related: List<RelatedReport> = emptyList(),
    val target: ReportTargetState,
    val canResolve: Boolean = false,
    val canAct: Boolean = false,
    val canBan: Boolean = false,
    val canRemoveContent: Boolean = false,
)

/** Response of `GET /api/admin/reports/summary`. */
@Serializable
data class ReportSummary(val open: Int = 0)

/**
 * How a report ends, with every open report on the same content. A dismissed one can't remove, clear
 * or ban anything; doing any of that needs a [ground].
 */
@Serializable
data class ReportResolution(
    val decision: Decision,
    val note: String? = null,
    val removeContent: Boolean? = null,
    val clearProfile: List<ProfilePart>? = null,
    val ban: Ban? = null,
    val ground: AdminGround? = null,
) {
    @Serializable
    enum class Decision {
        @SerialName("resolve") Resolve,
        @SerialName("dismiss") Dismiss,
    }

    @Serializable
    enum class ProfilePart {
        @SerialName("bio") Bio,
        @SerialName("avatar") Avatar,
        @SerialName("banner") Banner,
        @SerialName("name") Name,
    }

    /** The banned account sees [reason]. */
    @Serializable
    data class Ban(val reason: String)
}

/** An appeal against a moderation decision. */
@Serializable
data class AdminAppeal(
    val id: String,
    val text: String,
    /** `open`, `upheld` or `reversed`. */
    val status: String,
    val staffNote: String? = null,
    val resolvedByHandle: String? = null,
    val resolvedAt: String? = null,
    val createdAt: String,
    val userHandle: String,
    val decision: Decision,
) {
    @Serializable
    data class Decision(
        val id: String,
        val action: String,
        val targetType: String,
        val targetKey: String? = null,
        val excerpt: String = "",
        val groundType: AdminGround.Type,
        val groundRef: String,
        val facts: String = "",
        val decidedByHandle: String? = null,
        val decidedById: String? = null,
        val automatedDecision: Boolean = false,
        val createdAt: String,
    )
}

/** Response of `GET /api/admin/appeals`. */
@Serializable
data class AdminAppeals(val appeals: List<AdminAppeal> = emptyList())

/** An upload that matched known abuse material. The material itself is never sent. */
@Serializable
data class SafetyIncident(
    val id: String,
    val userId: String? = null,
    val handle: String = "",
    val surface: String,
    val provider: String,
    val matchId: String? = null,
    val sha256: String,
    val mime: String = "",
    val size: Long = 0,
    val ip: String? = null,
    /** Kept past the usual retention. */
    val hold: Boolean = false,
    val reportedBkaAt: String? = null,
    val bkaRef: String? = null,
    val reportedNcmecAt: String? = null,
    val ncmecRef: String? = null,
    val note: String? = null,
    val createdAt: String,
)

/** Response of `GET /api/admin/safety/incidents`. */
@Serializable
data class SafetyIncidents(val incidents: List<SafetyIncident> = emptyList())

/** What to change about an incident; null fields stay as they are. An empty [note] removes it. */
@Serializable
data class SafetyIncidentChange(
    val bkaRef: String? = null,
    val ncmecRef: String? = null,
    val hold: Boolean? = null,
    val note: String? = null,
)

/** The incident a flagged image was turned into. */
@Serializable
data class SuspectedIncident(val incident: String)

/** A message from the contact form. */
@Serializable
data class ContactMessage(
    val id: String,
    val name: String? = null,
    val email: String? = null,
    val message: String,
    val handledAt: String? = null,
    val handledByHandle: String? = null,
    val createdAt: String,
)

/** Response of `GET /api/admin/contact`. */
@Serializable
data class ContactMessages(val messages: List<ContactMessage> = emptyList())

/** A voice chat as staff see it. */
@Serializable
data class AdminVoiceChat(
    val postId: String,
    val title: String = "",
    /** `people`, `friends` or `public`. */
    val audience: String,
    val participantCount: Int = 0,
    val startedAt: String,
    val endedAt: String? = null,
    val hidden: Boolean = false,
    val host: Host,
) {
    @Serializable
    data class Host(val id: String, val handle: String, val name: String = "")
}

/** Response of `GET /api/admin/voice-chats`: the live ones, and those that ended in the last day. */
@Serializable
data class AdminVoiceChats(
    val available: Boolean = false,
    val server: Server,
    val maxParticipants: Int = 0,
    val live: List<AdminVoiceChat> = emptyList(),
    val recent: List<AdminVoiceChat> = emptyList(),
) {
    @Serializable
    data class Server(val status: String, val checkedAt: String, val latencyMs: Double = 0.0, val rooms: Int? = null)
}
