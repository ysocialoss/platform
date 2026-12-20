package cc.ysocial.shared.api

import cc.ysocial.shared.contract.TopicSummary
import cc.ysocial.shared.contract.TrendingTopics
import kotlin.js.JsName
import kotlin.js.JsStatic
import kotlin.js.Promise
import kotlinx.coroutines.MainScope
import web.abort.AbortSignal

/**
 * Topics for JS/TypeScript: `GET /api/topics` and `GET /api/topics/:name`. Results are plain
 * objects in the API's JSON shape. See `AuthApi` for errors and aborts.
 */
@JsExport
@JsName("TopicsApi")
class TopicsApiJs private constructor() {
    companion object {
        private val scope = MainScope()
        private val api = FeedApi(webClient())

        /**
         * Topic Sum JS Wrapper
         */
        @JsStatic
        fun topicSummary(topic: String, signal: AbortSignal? = null): Promise<dynamic> =
            scope.abortablePromise(signal) { toPlain(TopicSummary.serializer(), api.topicSummary(topic)) }

        /**
         * Trending Topic JS Wrapper
         */
        @JsStatic
        fun trendingTopics(signal: AbortSignal? = null): Promise<dynamic> =
            scope.abortablePromise(signal) { toPlain(TrendingTopics.serializer(), api.trendingTopics()) }
    }
}
