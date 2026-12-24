package cc.ysocial.shared.api.admin

import cc.ysocial.shared.contract.ActivityFacets
import cc.ysocial.shared.contract.ActivityPage
import cc.ysocial.shared.contract.ActivityQuery
import cc.ysocial.shared.contract.AdminChangelog
import cc.ysocial.shared.contract.AdminFeatures
import cc.ysocial.shared.contract.AdminOverview
import cc.ysocial.shared.contract.AdminQueues
import cc.ysocial.shared.contract.ChangelogDraft
import cc.ysocial.shared.contract.CreatedChangelogEntry
import cc.ysocial.shared.contract.CreatedRelease
import cc.ysocial.shared.contract.InviteDefault
import cc.ysocial.shared.contract.LiveBuilds
import cc.ysocial.shared.contract.ReleaseInput
import cc.ysocial.shared.contract.SystemStatus
import cc.ysocial.shared.contract.UnreleasedChangelog
import cc.ysocial.shared.network.decode
import io.ktor.client.HttpClient
import io.ktor.client.request.delete
import io.ktor.client.request.parameter
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.http.ParametersBuilder
import io.ktor.http.formUrlEncode
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The state of ysocial for staff: overview, queues, history, system status, changelog and features. */
class AdminDashboardApi(private val client: HttpClient) {

    /**
     * `GET /api/admin/session`: succeeds for signed-in staff. Fails with 401 when signed out and
     * `ApiError(403, "staff_required")` for everybody else.
     */
    suspend fun session() {
        client.load("session")
    }

    /** `GET /api/admin/overview`. [query] narrows the recent accounts and posts down. */
    suspend fun overview(query: String = ""): AdminOverview = client.load("overview") { parameter("q", query) }.decode()

    /** `GET /api/admin/queues` */
    suspend fun queues(): AdminQueues = client.load("queues").decode()

    /** `GET /api/admin/activity` */
    suspend fun activity(query: ActivityQuery = ActivityQuery()): ActivityPage = client.load("activity") {
        query.filters().forEach { (name, value) -> parameter(name, value) }
        parameter("page", query.page)
        parameter("pageSize", query.pageSize)
    }.decode()

    /** `GET /api/admin/activity/facets` */
    suspend fun activityFacets(): ActivityFacets = client.load("activity/facets").decode()

    /** `GET /api/admin/system` */
    suspend fun system(): SystemStatus = client.load("system").decode()

    /** `GET /api/admin/changelog`: what's waiting for a release, and the last 100 released entries. */
    suspend fun changelog(): AdminChangelog = client.load("changelog").decode()

    /** `GET /api/admin/changelog/unreleased`, of every app or only [app]. */
    suspend fun unreleasedChangelog(app: String? = null): UnreleasedChangelog =
        client.load("changelog/unreleased") { parameter("app", app) }.decode()

    /** `POST /api/admin/changelog` */
    suspend fun createChangelogEntry(entry: ChangelogDraft): CreatedChangelogEntry =
        client.post("api/admin/changelog") { json(entry.body()) }.decode()

    /** `PATCH /api/admin/changelog/:id`. Fails with `ApiError(409, "changelog_entry_released")`. */
    suspend fun updateChangelogEntry(id: String, entry: ChangelogDraft) {
        client.patch("api/admin/changelog/${id.segment}") { json(entry.body()) }
    }

    /** `DELETE /api/admin/changelog/:id`. Fails with `ApiError(409, "changelog_entry_released")`. */
    suspend fun removeChangelogEntry(id: String) {
        client.delete("api/admin/changelog/${id.segment}")
    }

    /** `GET /api/admin/changelog/builds` */
    suspend fun liveBuilds(): LiveBuilds = client.load("changelog/builds").decode()

    /** `POST /api/admin/changelog/releases`. Admins only. Fails with `release_exists` or `release_empty`. */
    suspend fun release(input: ReleaseInput): CreatedRelease =
        client.post("api/admin/changelog/releases") { json(input) }.decode()

    /** `GET /api/admin/features` */
    suspend fun features(): AdminFeatures = client.load("features").decode()

    /** `GET /api/admin/features/invites` */
    suspend fun inviteDefault(): InviteDefault = client.load("features/invites").decode()

    /** `PUT /api/admin/features/invites`. A null [allowance] goes back to the standard. Admins only. */
    suspend fun setInviteDefault(allowance: Int?): InviteDefault = client.put("api/admin/features/invites") {
        // Built by hand: the client's own Json leaves nulls out, and here null means something.
        json(buildJsonObject { put("allowance", allowance) })
    }.decode()

    // The client's own Json leaves defaults out; clearing an entry's text has to arrive.
    private fun ChangelogDraft.body() = buildJsonObject {
        put("app", app)
        put("category", category.id)
        put("title", title)
        put("body", body)
    }

    companion object {
        /**
         * `GET /api/admin/activity/export`, to download: everything [query] matches (pages don't count) as
         * [format] `csv` or `json`. [baseUrl] is the API's, or empty on its own origin.
         */
        fun activityExportUrl(baseUrl: String, query: ActivityQuery, format: String): String {
            val parameters = ParametersBuilder().apply {
                append("format", format)
                query.filters().forEach { (name, value) -> append(name, value) }
            }
            return baseUrl.trimEnd('/') + "/api/admin/activity/export?" + parameters.build().formUrlEncode()
        }

        private fun ActivityQuery.filters(): List<Pair<String, String>> = listOf(
            "q" to q, "action" to action, "actor" to actor, "target" to target, "targetId" to targetId,
            "from" to from, "to" to to, "sort" to sort,
        ).mapNotNull { (name, value) -> value?.let { name to it } }
    }
}
