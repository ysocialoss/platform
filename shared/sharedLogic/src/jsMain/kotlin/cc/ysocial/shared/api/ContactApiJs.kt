package cc.ysocial.shared.api

import kotlin.js.JsName
import kotlin.js.JsStatic
import kotlin.js.Promise
import kotlinx.coroutines.MainScope

/** [ContactApi] for JS/TypeScript. Works signed out. See `AuthApi` for errors. */
@JsExport
@JsName("ContactApi")
class ContactApiJs private constructor() {
    companion object {
        private val scope = MainScope()
        private val api = ContactApi(webClient())

        /** The shortest message the server takes, trimmed. */
        @JsStatic
        val MESSAGE_MIN: Int = ContactInput.MESSAGE_MIN

        /** The longest message the server takes. */
        @JsStatic
        val MESSAGE_MAX: Int = ContactInput.MESSAGE_MAX

        /** Sends a message to the people running the server. [input] is `{ message, name?, email?, website? }`. */
        @JsStatic
        fun send(input: dynamic): Promise<Unit> =
            scope.abortablePromise(null) { api.send(fromPlain(ContactInput.serializer(), input)) }
    }
}
