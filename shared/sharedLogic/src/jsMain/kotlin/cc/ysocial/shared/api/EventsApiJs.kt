package cc.ysocial.shared.api

import cc.ysocial.shared.contract.EventDetail
import cc.ysocial.shared.contract.EventImage
import cc.ysocial.shared.contract.EventList
import cc.ysocial.shared.contract.EventResults
import cc.ysocial.shared.contract.GalleryPage
import cc.ysocial.shared.contract.OwnSubmission
import cc.ysocial.shared.contract.VoteSummary
import kotlin.js.JsName
import kotlin.js.JsStatic
import kotlin.js.Promise
import kotlinx.coroutines.MainScope
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonPrimitive
import web.abort.AbortSignal

/**
 * [EventsApi] for JS/TypeScript. Results are plain objects in the API's JSON shape. An entry's `data` is
 * by field key: a string, or a boolean for a checkbox. See `AuthApi` for errors and aborts.
 */
@JsExport
@JsName("EventsApi")
class EventsApiJs private constructor() {
    companion object {
        private val scope = MainScope()
        private val api = EventsApi(webClient())

        /** Resolves to `{ now, events }`. Works signed out. */
        @JsStatic
        fun list(signal: AbortSignal? = null): Promise<dynamic> =
            scope.abortablePromise(signal) { toPlain(EventList.serializer(), api.list()) }

        /** Resolves to `EventDetail`. Works signed out. */
        @JsStatic
        fun detail(slug: String, signal: AbortSignal? = null): Promise<dynamic> =
            scope.abortablePromise(signal) { toPlain(EventDetail.serializer(), api.detail(slug)) }

        /** Approved entries, [page] from 1. Resolves to `{ page, pageSize, total, submissions }`. */
        @JsStatic
        fun gallery(slug: String, page: Int = 1, signal: AbortSignal? = null): Promise<dynamic> =
            scope.abortablePromise(signal) { toPlain(GalleryPage.serializer(), api.gallery(slug, page)) }

        /** Resolves to `{ publishedAt, results }`, best place first. */
        @JsStatic
        fun results(slug: String, signal: AbortSignal? = null): Promise<dynamic> =
            scope.abortablePromise(signal) { toPlain(EventResults.serializer(), api.results(slug)) }

        /** Enters the event. Resolves to `OwnSubmission`. */
        @JsStatic
        fun submit(slug: String, data: dynamic): Promise<dynamic> =
            scope.abortablePromise(null) { toPlain(OwnSubmission.serializer(), api.submit(slug, fromPlain(entryData, data))) }

        /** Replaces an entry's data. Resolves to `OwnSubmission`. */
        @JsStatic
        fun update(slug: String, id: String, data: dynamic): Promise<dynamic> =
            scope.abortablePromise(null) { toPlain(OwnSubmission.serializer(), api.update(slug, id, fromPlain(entryData, data))) }

        /** Takes an entry back. */
        @JsStatic
        fun withdraw(slug: String, id: String): Promise<Unit> =
            scope.abortablePromise(null) { api.withdraw(slug, id) }

        /**
         * Uploads a JPEG, PNG or WebP for an image field: a `File`, `Blob`, `ArrayBuffer` or
         * `Uint8Array`. [fileName] defaults to the file's name. Resolves to `EventImage`.
         */
        @JsStatic
        fun uploadImage(slug: String, image: dynamic, fileName: String? = null, signal: AbortSignal? = null): Promise<dynamic> =
            scope.abortablePromise(signal) { toPlain(EventImage.serializer(), api.uploadImage(slug, bytesOf(image), fileName ?: (image.name as? String))) }

        /** Drops an uploaded image that won't be sent. */
        @JsStatic
        fun discardImage(slug: String, id: String): Promise<Unit> =
            scope.abortablePromise(null) { api.discardImage(slug, id) }

        /** Resolves to `{ votesUsed, votesRemaining }`. */
        @JsStatic
        fun vote(slug: String, submissionId: String): Promise<dynamic> =
            scope.abortablePromise(null) { toPlain(VoteSummary.serializer(), api.vote(slug, submissionId)) }

        /** Takes a vote back. Resolves to `{ votesUsed, votesRemaining }`. */
        @JsStatic
        fun unvote(slug: String, submissionId: String): Promise<dynamic> =
            scope.abortablePromise(null) { toPlain(VoteSummary.serializer(), api.unvote(slug, submissionId)) }
    }
}

private val entryData = MapSerializer(String.serializer(), JsonPrimitive.serializer())
