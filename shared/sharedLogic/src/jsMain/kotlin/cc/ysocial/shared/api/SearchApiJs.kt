package cc.ysocial.shared.api

import cc.ysocial.shared.contract.SearchOverview
import cc.ysocial.shared.contract.SearchTopicsPage
import cc.ysocial.shared.contract.SearchUsersPage
import kotlin.js.JsName
import kotlin.js.JsStatic
import kotlin.js.Promise
import kotlinx.coroutines.MainScope
import web.abort.AbortSignal

/**
 * [SearchApi] for JS/TypeScript: `GET /api/search`. Results are plain objects in the API's JSON
 * shape. Works signed out. See `AuthApi` for errors and aborts.
 */
@JsExport
@JsName("SearchApi")
class SearchApiJs private constructor() {
    companion object {
        private val scope = MainScope()
        private val api = SearchApi(webClient())

        /** The best three people and topics. Resolves to `{ users, topics, moreUsers, moreTopics }`. */
        @JsStatic
        fun overview(query: String, signal: AbortSignal? = null): Promise<dynamic> =
            scope.abortablePromise(signal) { toPlain(SearchOverview.serializer(), api.overview(query)) }

        /** 20 people per page, best matches first. Resolves to `{ users, nextCursor }`. */
        @JsStatic
        fun users(query: String, cursor: String? = null, signal: AbortSignal? = null): Promise<dynamic> =
            scope.abortablePromise(signal) { toPlain(SearchUsersPage.serializer(), api.users(query, cursor)) }

        /** 20 topics per page, best matches first. Resolves to `{ topics, nextCursor }`. */
        @JsStatic
        fun topics(query: String, cursor: String? = null, signal: AbortSignal? = null): Promise<dynamic> =
            scope.abortablePromise(signal) { toPlain(SearchTopicsPage.serializer(), api.topics(query, cursor)) }
    }
}
