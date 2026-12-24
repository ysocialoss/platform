package cc.ysocial.shared.contract

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** A number on the overview, already formatted. */
@Serializable
data class AdminMetric(val label: String, val value: String, val detail: String = "")

/** Response of `GET /api/admin/overview`. */
@Serializable
data class AdminOverview(
    val metrics: List<AdminMetric> = emptyList(),
    val recentUsers: List<AdminUserSummary> = emptyList(),
    val recentPosts: List<AdminPost> = emptyList(),
)

/** Response of `GET /api/admin/queues`: what's waiting for staff. Null for queues only admins see. */
@Serializable
data class AdminQueues(
    val role: AdminRole,
    val reports: Int? = null,
    val appeals: Int? = null,
    val waitlist: Int? = null,
    val flags: Int? = null,
    val contact: Int? = null,
    val safety: Int? = null,
)

/** Something staff did. */
@Serializable
data class ActivityEntry(
    val id: String,
    val actorId: String,
    val actorHandle: String,
    val targetId: String,
    val targetHandle: String = "",
    val action: String,
    val detail: String? = null,
    val createdAt: String,
)

/** Response of `GET /api/admin/activity`. */
@Serializable
data class ActivityPage(
    val entries: List<ActivityEntry> = emptyList(),
    val hasNextPage: Boolean = false,
    val total: Int = 0,
    val pageSize: Int = 25,
)

/** What to list or export. Null leaves a filter out. [from] and [to] are ISO 8601. */
@Serializable
data class ActivityQuery(
    val q: String? = null,
    /** Actions, separated by commas. */
    val action: String? = null,
    val actor: String? = null,
    val target: String? = null,
    val targetId: String? = null,
    val from: String? = null,
    val to: String? = null,
    /** `newest` or `oldest`. */
    val sort: String? = null,
    val page: Int? = null,
    /** 25, 50 or 100. */
    val pageSize: Int? = null,
)

/** How much happened on a [day], `YYYY-MM-DD`. */
@Serializable
data class DayCount(val day: String, val count: Int)

/** Response of `GET /api/admin/activity/facets`: what the activity can be filtered by, and how much there is. */
@Serializable
data class ActivityFacets(
    val actions: List<ActionCount> = emptyList(),
    val actors: List<ActorCount> = emptyList(),
    val totals: Totals = Totals(),
    val byDay: List<DayCount> = emptyList(),
) {
    @Serializable
    data class ActionCount(val action: String, val count: Int)

    @Serializable
    data class ActorCount(val id: String, val handle: String, val count: Int)

    @Serializable
    data class Totals(
        val total: Int = 0,
        val last24h: Int = 0,
        val last7d: Int = 0,
        val last30d: Int = 0,
        val first: String? = null,
    )
}

/** An entry of the changelog as staff edit it. */
@Serializable
data class AdminChangelogEntry(
    val id: String,
    /** `web`, `api`, `web-admin`, `android` or `mobile`. */
    val app: String,
    val category: ChangelogCategory,
    val title: String,
    val body: String = "",
    val publishedAt: String? = null,
    val createdAt: String,
    val releaseTag: String? = null,
)

/** Response of `GET /api/admin/changelog`. */
@Serializable
data class AdminChangelog(
    val unreleased: List<AdminChangelogEntry> = emptyList(),
    val released: List<AdminChangelogEntry> = emptyList(),
)

/** Response of `GET /api/admin/changelog/unreleased`. */
@Serializable
data class UnreleasedChangelog(val entries: List<AdminChangelogEntry> = emptyList())

/** A changelog entry to create or save. */
@Serializable
data class ChangelogDraft(val app: String, val category: ChangelogCategory, val title: String, val body: String = "")

/** Response of `GET /api/admin/changelog/builds`: what's live; null when it can't be found out. */
@Serializable
data class LiveBuilds(val web: String? = null, val android: String? = null)

/** Ships the entries [entryIds] of [app] as [tag]. The web and Android need the [build] they shipped in. */
@Serializable
data class ReleaseInput(val app: String, val tag: String, val entryIds: List<String>, val build: String? = null)

/** A release and how many [entries] it shipped. */
@Serializable
data class CreatedRelease(val id: String, val entries: Int = 0)

@Serializable
data class CreatedChangelogEntry(val id: String)

/** A part of ysocial staff can set up. */
@Serializable
data class AdminFeature(val id: String, val title: String, val description: String = "")

/** Response of `GET /api/admin/features`. */
@Serializable
data class AdminFeatures(val features: List<AdminFeature> = emptyList())

/** How many invites everyone gets who has no allowance of their own. */
@Serializable
data class InviteDefault(
    val allowance: Int,
    /** What it is while not [changed]. */
    val standard: Int = 0,
    val changed: Boolean = false,
    val customUsers: Int = 0,
    val followingUsers: Int = 0,
    val canEdit: Boolean = false,
)

/** A part of the system status. [data] is null when the server failed to read it. */
@Serializable(with = StatusSectionSerializer::class)
data class StatusSection<T : Any>(val data: T?)

/** Keeps the API's shape: the data itself, or `{ "error": true }`. */
internal class StatusSectionSerializer<T : Any>(private val element: KSerializer<T>) : KSerializer<StatusSection<T>> {
    override val descriptor: SerialDescriptor = JsonElement.serializer().descriptor

    override fun deserialize(decoder: Decoder): StatusSection<T> {
        val json = decoder as? JsonDecoder ?: error("StatusSection only supports the Json format")
        val value = json.decodeJsonElement()
        if (value is JsonObject && "error" in value) return StatusSection(null)
        return StatusSection(json.json.decodeFromJsonElement(element, value))
    }

    override fun serialize(encoder: Encoder, value: StatusSection<T>) {
        val json = encoder as? JsonEncoder ?: error("StatusSection only supports the Json format")
        val data = value.data
        json.encodeJsonElement(
            if (data == null) JsonObject(mapOf("error" to JsonPrimitive(true))) else json.json.encodeToJsonElement(element, data),
        )
    }
}

/** Response of `GET /api/admin/system`. */
@Serializable
data class SystemStatus(
    val generatedAt: String,
    val services: Map<String, ServiceProbe> = emptyMap(),
    val runtime: RuntimeStatus,
    val configured: Map<String, Boolean> = emptyMap(),
    val database: StatusSection<DatabaseStatus>,
    val queues: StatusSection<QueueStatus>,
    val community: StatusSection<CommunityStatus>,
    val moderation: StatusSection<ModerationStatus>,
    val feed: StatusSection<FeedStatus>? = null,
)

/** How a service answered. [status] is `ok`, `off`, `rate_limited` or what's wrong. */
@Serializable
data class ServiceProbe(val status: String, val checkedAt: String, val latencyMs: Double = 0.0)

@Serializable
data class RuntimeStatus(
    val node: String,
    val platform: String,
    val pid: Int,
    val environment: String,
    val startedAt: String,
    val uptimeSeconds: Long,
    val draining: Boolean = false,
    val memory: Memory,
    val eventLoopMs: Delay,
    val host: Host,
    val liveStreams: LiveStreams,
) {
    /** In bytes. */
    @Serializable
    data class Memory(val rss: Long, val heapUsed: Long, val heapTotal: Long, val external: Long)

    @Serializable
    data class Delay(val mean: Double, val p99: Double, val max: Double)

    @Serializable
    data class Host(val cores: Int, val load: List<Double> = emptyList(), val memoryTotal: Long, val memoryFree: Long)

    @Serializable
    data class LiveStreams(val open: Int, val max: Int)
}

@Serializable
data class DatabaseStatus(
    val version: String,
    val sizeBytes: Long,
    val startedAt: String,
    val latencyMs: Double,
    val connections: Connections,
    val pool: Pool,
    /** From 0 to 1. */
    val cacheHitRatio: Double? = null,
    val transactions: Transactions,
    val deadlocks: Long = 0,
    val migrations: Migrations? = null,
    val tables: List<Table> = emptyList(),
) {
    @Serializable
    data class Connections(val open: Int, val max: Int)

    @Serializable
    data class Pool(val total: Int, val idle: Int, val waiting: Int, val max: Int)

    @Serializable
    data class Transactions(val commits: Long, val rollbacks: Long)

    @Serializable
    data class Migrations(val applied: Int)

    @Serializable
    data class Table(val name: String, val rows: Long, val bytes: Long)
}

@Serializable
data class QueueStatus(
    val mediaDeletions: MediaDeletions,
    val voiceJobs: VoiceJobs,
    val githubContributions: GithubContributions,
    val pushDeliveries: PushDeliveries,
    val pushSubscriptions: Int,
) {
    @Serializable
    data class MediaDeletions(val pending: Int, val due: Int, val retrying: Int)

    @Serializable
    data class VoiceJobs(val pending: Int, val failed: Int)

    @Serializable
    data class GithubContributions(val due: Int)

    @Serializable
    data class PushDeliveries(val pending: Int, val retrying: Int)
}

@Serializable
data class CommunityStatus(
    val users: Users,
    val posts: Posts,
    val activeSessions: Int,
    val images: Int,
    val conversations: Int,
    val signupsByDay: List<DayCount> = emptyList(),
    val postsByDay: List<DayCount> = emptyList(),
) {
    @Serializable
    data class Users(
        val total: Int,
        val pendingApproval: Int,
        val banned: Int,
        val admins: Int,
        val moderators: Int,
        val ogs: Int,
        val signups7d: Int,
    )

    @Serializable
    data class Posts(val total: Int, val topLevel: Int, val replies: Int, val last7d: Int)
}

@Serializable
data class ModerationStatus(
    val openReports: Int,
    val oldestOpenReportAt: String? = null,
    val reports7d: Int,
    val handled7d: Int,
    val imageFlags7d: Int,
    val actions24h: Int,
    val actions7d: Int,
    val waitlist: Int,
    val openByReason: List<ReasonCount> = emptyList(),
) {
    @Serializable
    data class ReasonCount(val reason: String, val count: Int)
}

@Serializable
data class FeedStatus(
    val events: Long,
    val events24h: Long,
    val trackedUsers7d: Int,
    val personalizationOff: Int,
    val byType24h: List<TypeCount> = emptyList(),
    val eventsByDay: List<DayCount> = emptyList(),
) {
    @Serializable
    data class TypeCount(val type: String, val count: Int)
}
