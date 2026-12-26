package cc.ysocial.shared.api

import kotlin.js.JsName
import kotlin.js.JsStatic
import kotlin.js.Promise
import kotlinx.coroutines.MainScope
import kotlinx.serialization.builtins.ListSerializer
import web.abort.AbortSignal

/**
 * [LinkedAccountsApi] for JS/TypeScript: accounts and domains on the viewer's profile. `provider` is
 * `"discord"`, `"twitch"`, `"steam"`, `"spotify"` or `"apple_music"`; `returnTo` is `"profile"` or
 * `"settings"`, the page to come back to. See `AuthApi` for errors and aborts.
 */
@JsExport
@JsName("LinkedAccountsApi")
class LinkedAccountsApiJs private constructor() {
    companion object {
        private val scope = MainScope()
        private val api = LinkedAccountsApi(webClient())

        private val profiles = ProfilesApi(webClient())

        /** Resolves to `{ provider, configured, connection }[]`. */
        @JsStatic
        fun providers(signal: AbortSignal? = null): Promise<dynamic> =
            scope.abortablePromise(signal) { toPlain(ListSerializer(ProviderState.serializer()), api.providers()) }

        /** Resolves to the URL to sign in to [provider] at. */
        @JsStatic
        fun connect(provider: String, returnTo: String = "settings"): Promise<String> =
            scope.abortablePromise(null) { api.connect(connectionProvider(provider), connectReturn(returnTo)) }

        /** Links Spotify or Apple Music by a profile link. Resolves to `LinkedAccount`. */
        @JsStatic
        fun link(provider: String, url: String): Promise<dynamic> =
            scope.abortablePromise(null) { toPlain(LinkedAccount.serializer(), api.link(connectionProvider(provider), url)) }

        /** Whether the profile shows the account. Resolves to `LinkedAccount`. */
        @JsStatic
        fun setVisible(provider: String, visible: Boolean): Promise<dynamic> =
            scope.abortablePromise(null) { toPlain(LinkedAccount.serializer(), api.setVisible(connectionProvider(provider), visible)) }

        /** Unlinks the account. */
        @JsStatic
        fun disconnect(provider: String): Promise<Unit> =
            scope.abortablePromise(null) { api.disconnect(connectionProvider(provider)) }

        /** Which of [handles] (at most 50) are live on Twitch. Resolves to their Twitch logins by handle. */
        @JsStatic
        fun twitchLive(handles: Array<String>, signal: AbortSignal? = null): Promise<dynamic> =
            scope.abortablePromise(signal) { profiles.twitchLive(handles.toList()).let { live -> plainObject(*live.toList().toTypedArray()) } }

        /** Resolves to `{ configured, github: { login, contributionCount, displayOnProfile } | null }`. */
        @JsStatic
        fun github(signal: AbortSignal? = null): Promise<dynamic> =
            scope.abortablePromise(signal) { toPlain(GithubState.serializer(), api.github()) }

        /** Resolves to the URL to sign in to GitHub at. Without [returnTo] the server picks the page after it. */
        @JsStatic
        fun connectGithub(returnTo: String? = null): Promise<String> =
            scope.abortablePromise(null) { api.connectGithub(returnTo?.let(::connectReturn)) }

        /** Counts the contributions again. Resolves to `{ login, contributionCount, displayOnProfile }` or `null`. */
        @JsStatic
        fun refreshGithub(): Promise<dynamic> =
            scope.abortablePromise(null) { api.refreshGithub()?.let { toPlain(GithubAccount.serializer(), it) } }

        /** Whether the profile shows GitHub. Resolves to `{ login, contributionCount, displayOnProfile }` or `null`. */
        @JsStatic
        fun setGithubVisible(visible: Boolean): Promise<dynamic> =
            scope.abortablePromise(null) { api.setGithubVisible(visible)?.let { toPlain(GithubAccount.serializer(), it) } }

        /** Unlinks GitHub. */
        @JsStatic
        fun disconnectGithub(): Promise<Unit> =
            scope.abortablePromise(null) { api.disconnectGithub() }

        /** Resolves to `{ domains, max }`. */
        @JsStatic
        fun domains(signal: AbortSignal? = null): Promise<dynamic> =
            scope.abortablePromise(signal) { toPlain(OwnedDomains.serializer(), api.domains()) }

        /** Adds a domain, to be verified with its `record`. Resolves to `OwnedDomain`. */
        @JsStatic
        fun addDomain(domain: String): Promise<dynamic> =
            scope.abortablePromise(null) { toPlain(OwnedDomain.serializer(), api.addDomain(domain)) }

        /** Looks for the DNS record. Resolves to `OwnedDomain`. */
        @JsStatic
        fun verifyDomain(id: String): Promise<dynamic> =
            scope.abortablePromise(null) { toPlain(OwnedDomain.serializer(), api.verifyDomain(id)) }

        /** A page at the DNS provider that adds the record. Resolves to `{ url, provider }`. */
        @JsStatic
        fun domainConnect(id: String): Promise<dynamic> =
            scope.abortablePromise(null) { toPlain(DomainConnectPage.serializer(), api.domainConnectPage(id)) }

        /** Whether the profile shows the domain. Resolves to `OwnedDomain`. */
        @JsStatic
        fun setDomainVisible(id: String, visible: Boolean): Promise<dynamic> =
            scope.abortablePromise(null) { toPlain(OwnedDomain.serializer(), api.setDomainVisible(id, visible)) }

        /** Removes a domain. */
        @JsStatic
        fun removeDomain(id: String): Promise<Unit> =
            scope.abortablePromise(null) { api.removeDomain(id) }
    }
}

private fun connectionProvider(id: String): ConnectionProvider =
    ConnectionProvider.entries.firstOrNull { it.id == id } ?: throw IllegalArgumentException("Unknown provider: $id")

private fun connectReturn(id: String): ConnectReturn =
    ConnectReturn.entries.firstOrNull { it.id == id } ?: throw IllegalArgumentException("Unknown page to return to: $id")
