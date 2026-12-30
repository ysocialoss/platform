package cc.ysocial.shared

import cc.ysocial.shared.api.AccountApi
import cc.ysocial.shared.api.AdventApi
import cc.ysocial.shared.api.AuthApi
import cc.ysocial.shared.api.BlocksApi
import cc.ysocial.shared.api.CelebrationsApi
import cc.ysocial.shared.api.ChangelogApi
import cc.ysocial.shared.api.DmSocket
import cc.ysocial.shared.api.DraftsApi
import cc.ysocial.shared.api.FeedApi
import cc.ysocial.shared.api.GifsApi
import cc.ysocial.shared.api.InvitesApi
import cc.ysocial.shared.api.LinkedAccountsApi
import cc.ysocial.shared.api.LiveFeed
import cc.ysocial.shared.api.ModerationApi
import cc.ysocial.shared.api.NotificationSettingsApi
import cc.ysocial.shared.api.NotificationsApi
import cc.ysocial.shared.api.PaintsApi
import cc.ysocial.shared.api.PostImagesApi
import cc.ysocial.shared.api.PostsApi
import cc.ysocial.shared.api.PresenceApi
import cc.ysocial.shared.api.ProfilesApi
import cc.ysocial.shared.api.ReportsApi
import cc.ysocial.shared.api.SearchApi
import cc.ysocial.shared.api.SongsApi
import cc.ysocial.shared.api.SuggestionsApi
import cc.ysocial.shared.api.VoiceChatsApi
import cc.ysocial.shared.api.VoicesApi
import cc.ysocial.shared.dm.DmApi
import cc.ysocial.shared.dm.DmCallsApi
import cc.ysocial.shared.network.HttpClientFactory
import cc.ysocial.shared.network.SessionAuth
import cc.ysocial.shared.network.SessionTokenStore

/**
 * Every API of the server at [baseUrl], for the Apple app. Swift doesn't see Kotlin's default
 * arguments, so this builds the HTTP client and the API classes for it. Keep one per process.
 *
 * With a [tokenStore] (keep it in the Keychain), requests carry its session token; without one
 * they are signed out.
 */
class YsocialClient(baseUrl: String, tokenStore: SessionTokenStore?) {
    private val http = HttpClientFactory.create(
        baseUrl = baseUrl,
        auth = tokenStore?.let { SessionAuth.Token(it) } ?: SessionAuth.Browser,
    )

    val account = AccountApi(http)
    val advent = AdventApi(http)
    val auth = AuthApi(http, tokenStore)
    val blocks = BlocksApi(http)
    val celebrations = CelebrationsApi(http)
    val changelog = ChangelogApi(http)
    val dms = DmApi(http)
    val dmCalls = DmCallsApi(http)
    val dmSocket = DmSocket(http, baseUrl)
    val drafts = DraftsApi(http)
    val feed = FeedApi(http)
    val gifs = GifsApi(http)
    val invites = InvitesApi(http)
    val linkedAccounts = LinkedAccountsApi(http)
    val liveFeed = LiveFeed(http)
    val moderation = ModerationApi(http)
    val notifications = NotificationsApi(http)
    val notificationSettings = NotificationSettingsApi(http)
    val paints = PaintsApi(http)
    val postImages = PostImagesApi(http)
    val posts = PostsApi(http)
    val presence = PresenceApi(http)
    val profiles = ProfilesApi(http)
    val reports = ReportsApi(http)
    val search = SearchApi(http)
    val songs = SongsApi(http)
    val suggestions = SuggestionsApi(http)
    val voiceChats = VoiceChatsApi(http)
    val voices = VoicesApi(http)

    /** Closes the connections. The client can't be used afterwards. */
    fun close() = http.close()
}
