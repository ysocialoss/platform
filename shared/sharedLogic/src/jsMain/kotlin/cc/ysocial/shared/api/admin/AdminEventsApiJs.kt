package cc.ysocial.shared.api.admin

import cc.ysocial.shared.api.abortablePromise
import cc.ysocial.shared.api.admin.AdminEventsApi.EventChanges
import cc.ysocial.shared.api.bytesOf
import cc.ysocial.shared.api.fromPlain
import cc.ysocial.shared.api.toPlain
import cc.ysocial.shared.api.webClient
import cc.ysocial.shared.contract.AdminEventDetail
import cc.ysocial.shared.contract.AdminEventList
import cc.ysocial.shared.contract.AdminSubmissionPage
import cc.ysocial.shared.contract.EventField
import cc.ysocial.shared.contract.EventImage
import cc.ysocial.shared.contract.EventRanking
import cc.ysocial.shared.contract.EventReview
import cc.ysocial.shared.contract.EventSchedule
import cc.ysocial.shared.contract.EventSettings
import cc.ysocial.shared.contract.EventStageInput
import cc.ysocial.shared.contract.EventVisibility
import cc.ysocial.shared.contract.PublishedWinners
import cc.ysocial.shared.contract.WinnersInput
import cc.ysocial.shared.network.HttpClientFactory
import kotlin.js.JsName
import kotlin.js.JsStatic
import kotlin.js.Promise
import kotlinx.coroutines.MainScope
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import web.abort.AbortSignal

/**
 * [AdminEventsApi] for JS/TypeScript, for the staff dashboard. Results are plain objects in the API's JSON shape.
 * See `AuthApi` for errors and aborts.
 */
@JsExport
@JsName("AdminEventsApi")
class AdminEventsApiJs private constructor() {
    companion object {
        private val scope = MainScope()
        private val api = AdminEventsApi(webClient())

        /** Resolves to `{ canEdit, events }`. */
        @JsStatic
        fun list(signal: AbortSignal? = null): Promise<dynamic> =
            scope.abortablePromise(signal) { toPlain(AdminEventList.serializer(), api.list()) }

        /** Resolves to `AdminEventDetail`. */
        @JsStatic
        fun detail(id: String, signal: AbortSignal? = null): Promise<dynamic> =
            scope.abortablePromise(signal) { toPlain(AdminEventDetail.serializer(), api.detail(id)) }

        /** Starts a draft. Resolves to `AdminEventDetail`. */
        @JsStatic
        fun create(slug: String, title: String): Promise<dynamic> =
            scope.abortablePromise(null) { toPlain(AdminEventDetail.serializer(), api.create(slug, title)) }

        /**
         * [changes] holds any of `title`, `tagline`, `description`, `rules`, `reward`, `visibility`, `settings`, `fields`,
         * `coverAssetId` and `coverSquareAssetId`; the last two may be `null`. Resolves to `AdminEventDetail`.
         */
        @JsStatic
        fun update(id: String, changes: dynamic): Promise<dynamic> =
            scope.abortablePromise(null) { toPlain(AdminEventDetail.serializer(), api.update(id, eventChanges(changes))) }

        /** Deletes a draft without entries. */
        @JsStatic
        fun remove(id: String): Promise<Unit> =
            scope.abortablePromise(null) { api.remove(id) }

        /** Resolves to `{ stages, currentStageId, nextStageId, overridden, phase }`. */
        @JsStatic
        fun stages(id: String, signal: AbortSignal? = null): Promise<dynamic> =
            scope.abortablePromise(signal) { toPlain(EventSchedule.serializer(), api.stages(id)) }

        /** Replaces the schedule with `{ id?, kind, title, blurb, startsAt, endsAt }[]`. Resolves to `AdminEventDetail`. */
        @JsStatic
        fun saveStages(id: String, stages: Array<dynamic>): Promise<dynamic> =
            scope.abortablePromise(null) { toPlain(AdminEventDetail.serializer(), api.saveStages(id, fromPlain(ListSerializer(EventStageInput.serializer()), stages))) }

        /** Holds the event in a stage; `null` follows the schedule again. Resolves to `AdminEventDetail`. */
        @JsStatic
        fun setStageOverride(id: String, stageId: String?): Promise<dynamic> =
            scope.abortablePromise(null) { toPlain(AdminEventDetail.serializer(), api.setStageOverride(id, stageId)) }

        /** A JPEG, PNG or WebP as a `File`, `Blob`, `ArrayBuffer` or `Uint8Array`. Resolves to `EventImage`. */
        @JsStatic
        fun uploadImage(id: String, image: dynamic, fileName: String? = null): Promise<dynamic> =
            scope.abortablePromise(null) { toPlain(EventImage.serializer(), api.uploadImage(id, bytesOf(image), fileName ?: (image.name as? String))) }

        /** `null` for entries of any [status]. Resolves to `{ page, pageSize, total, submissions }`. */
        @JsStatic
        fun submissions(id: String, status: String?, page: Int, signal: AbortSignal? = null): Promise<dynamic> =
            scope.abortablePromise(signal) { toPlain(AdminSubmissionPage.serializer(), api.submissions(id, status, page)) }

        /** [review] is `{ status, reviewNote, feedback }`. */
        @JsStatic
        fun review(id: String, submissionId: String, review: dynamic): Promise<Unit> =
            scope.abortablePromise(null) { api.review(id, submissionId, fromPlain(EventReview.serializer(), review)) }

        /** Resolves to `{ canEdit, resultsPublishedAt, submissions }`. */
        @JsStatic
        fun ranking(id: String, signal: AbortSignal? = null): Promise<dynamic> =
            scope.abortablePromise(signal) { toPlain(EventRanking.serializer(), api.ranking(id)) }

        /** [winners] is `{ results: { submissionId, place, note }[], badgeMaxPlace, badgeReason }`. Resolves to `{ skippedBadges, submissions }`. */
        @JsStatic
        fun publishWinners(id: String, winners: dynamic): Promise<dynamic> =
            scope.abortablePromise(null) { toPlain(PublishedWinners.serializer(), api.publishWinners(id, fromPlain(WinnersInput.serializer(), winners))) }

        /** Takes the results back. */
        @JsStatic
        fun unpublishWinners(id: String): Promise<Unit> =
            scope.abortablePromise(null) { api.unpublishWinners(id) }
    }
}

private fun eventChanges(changes: dynamic): EventChanges {
    val given = fromPlain(JsonObject.serializer(), changes)
    fun <T> read(name: String, serializer: KSerializer<T>): T? =
        given[name]?.let { HttpClientFactory.json.decodeFromJsonElement(serializer, it) }

    // Here null means "no cover", unlike a cover that isn't mentioned.
    fun cover(name: String) = given[name]?.let { EventChanges.Cover(it.jsonPrimitive.contentOrNull) }
    return EventChanges(
        title = read("title", String.serializer()),
        tagline = read("tagline", String.serializer()),
        description = read("description", String.serializer()),
        rules = read("rules", String.serializer()),
        reward = read("reward", String.serializer()),
        visibility = read("visibility", EventVisibility.serializer()),
        settings = read("settings", EventSettings.serializer()),
        fields = read("fields", ListSerializer(EventField.serializer())),
        cover = cover("coverAssetId"),
        coverSquare = cover("coverSquareAssetId"),
    )
}
