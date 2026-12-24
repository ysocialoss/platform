package cc.ysocial.shared.api.admin

import cc.ysocial.shared.api.abortablePromise
import cc.ysocial.shared.api.fromPlain
import cc.ysocial.shared.api.toPlain
import cc.ysocial.shared.api.webClient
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
import kotlin.js.JsName
import kotlin.js.JsStatic
import kotlin.js.Promise
import kotlinx.coroutines.MainScope
import web.abort.AbortSignal

/**
 * [AdminDashboardApi] for JS/TypeScript, for the staff dashboard. Results are plain objects in the API's JSON shape.
 * See `AuthApi` for errors and aborts.
 */
@JsExport
@JsName("AdminDashboardApi")
class AdminDashboardApiJs private constructor() {
    companion object {
        private val scope = MainScope()
        private val api = AdminDashboardApi(webClient())

        /** Resolves for signed-in staff, rejects with status 401 or 403 for everybody else. */
        @JsStatic
        fun session(signal: AbortSignal? = null): Promise<Unit> =
            scope.abortablePromise(signal) { api.session() }

        /** Resolves to `{ metrics, recentUsers, recentPosts }`. */
        @JsStatic
        fun overview(query: String, signal: AbortSignal? = null): Promise<dynamic> =
            scope.abortablePromise(signal) { toPlain(AdminOverview.serializer(), api.overview(query)) }

        /** Resolves to `{ role, reports, appeals, waitlist, flags, contact, safety }`; queues only admins see are `null`. */
        @JsStatic
        fun queues(signal: AbortSignal? = null): Promise<dynamic> =
            scope.abortablePromise(signal) { toPlain(AdminQueues.serializer(), api.queues()) }

        /** [query] is `{ q?, action?, actor?, target?, targetId?, from?, to?, sort?, page?, pageSize? }`. Resolves to `{ entries, hasNextPage, total, pageSize }`. */
        @JsStatic
        fun activity(query: dynamic, signal: AbortSignal? = null): Promise<dynamic> =
            scope.abortablePromise(signal) { toPlain(ActivityPage.serializer(), api.activity(fromPlain(ActivityQuery.serializer(), query))) }

        /** Resolves to `{ actions, actors, totals, byDay }`. */
        @JsStatic
        fun activityFacets(signal: AbortSignal? = null): Promise<dynamic> =
            scope.abortablePromise(signal) { toPlain(ActivityFacets.serializer(), api.activityFacets()) }

        /** Resolves to `SystemStatus`. A section the server failed to read is `{ error: true }`. */
        @JsStatic
        fun system(signal: AbortSignal? = null): Promise<dynamic> =
            scope.abortablePromise(signal) { toPlain(SystemStatus.serializer(), api.system()) }

        /** Resolves to `{ unreleased, released }`. */
        @JsStatic
        fun changelog(signal: AbortSignal? = null): Promise<dynamic> =
            scope.abortablePromise(signal) { toPlain(AdminChangelog.serializer(), api.changelog()) }

        /** Resolves to `{ entries }`, of every app or only [app]. */
        @JsStatic
        fun unreleasedChangelog(app: String? = null, signal: AbortSignal? = null): Promise<dynamic> =
            scope.abortablePromise(signal) { toPlain(UnreleasedChangelog.serializer(), api.unreleasedChangelog(app)) }

        /** [entry] is `{ app, category, title, body }`. Resolves to `{ id }`. */
        @JsStatic
        fun createChangelogEntry(entry: dynamic): Promise<dynamic> =
            scope.abortablePromise(null) { toPlain(CreatedChangelogEntry.serializer(), api.createChangelogEntry(fromPlain(ChangelogDraft.serializer(), entry))) }

        /** [entry] is `{ app, category, title, body }`. */
        @JsStatic
        fun updateChangelogEntry(id: String, entry: dynamic): Promise<Unit> =
            scope.abortablePromise(null) { api.updateChangelogEntry(id, fromPlain(ChangelogDraft.serializer(), entry)) }

        /** Deletes an entry that is not released yet. */
        @JsStatic
        fun removeChangelogEntry(id: String): Promise<Unit> =
            scope.abortablePromise(null) { api.removeChangelogEntry(id) }

        /** Resolves to `{ web, android }`; `null` when it can't be found out. */
        @JsStatic
        fun liveBuilds(signal: AbortSignal? = null): Promise<dynamic> =
            scope.abortablePromise(signal) { toPlain(LiveBuilds.serializer(), api.liveBuilds()) }

        /** [input] is `{ app, tag, entryIds, build? }`. Resolves to `{ id, entries }`. */
        @JsStatic
        fun release(input: dynamic): Promise<dynamic> =
            scope.abortablePromise(null) { toPlain(CreatedRelease.serializer(), api.release(fromPlain(ReleaseInput.serializer(), input))) }

        /** Resolves to `{ features }`. */
        @JsStatic
        fun features(signal: AbortSignal? = null): Promise<dynamic> =
            scope.abortablePromise(signal) { toPlain(AdminFeatures.serializer(), api.features()) }

        /** Resolves to `InviteDefault`. */
        @JsStatic
        fun inviteDefault(signal: AbortSignal? = null): Promise<dynamic> =
            scope.abortablePromise(signal) { toPlain(InviteDefault.serializer(), api.inviteDefault()) }

        /** `null` goes back to the standard. Resolves to `InviteDefault`. */
        @JsStatic
        fun setInviteDefault(allowance: Int?): Promise<dynamic> =
            scope.abortablePromise(null) { toPlain(InviteDefault.serializer(), api.setInviteDefault(allowance)) }

        /** Downloads everything [query] matches as [format], `csv` or `json`; see [activity]. */
        @JsStatic
        fun activityExportUrl(query: dynamic, format: String): String =
            AdminDashboardApi.activityExportUrl("", fromPlain(ActivityQuery.serializer(), query), format)
    }
}
