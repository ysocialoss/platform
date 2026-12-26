package cc.ysocial.shared.api

import cc.ysocial.shared.api.admin.AdminContentApiJs
import cc.ysocial.shared.api.admin.AdminDashboardApiJs
import cc.ysocial.shared.api.admin.AdminEventsApiJs
import cc.ysocial.shared.api.admin.AdminModerationApiJs
import cc.ysocial.shared.api.admin.AdminUsersApiJs
import kotlin.js.Promise
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.browser.window
import kotlinx.coroutines.await
import kotlinx.coroutines.test.runTest

/** The facades end to end: the requests the browser sends, and the plain objects web code gets back. */
class FacadeRequestsTest {

    private val realFetch: dynamic = window.asDynamic().fetch
    private val requests = mutableListOf<String>()
    private var answer = ""

    @BeforeTest
    fun stubFetch() {
        window.asDynamic().fetch = { input: dynamic, init: dynamic ->
            val url = js("new URL(typeof input === 'string' ? input : input.url || String(input))")
            val body: dynamic = init?.body
            val text = if (body == null) "" else js("typeof body === 'string' ? body : new TextDecoder().decode(body)") as String
            requests += "${init?.method ?: "GET"} ${url.pathname}${url.search} $text".trim()
            val content = answer
            val options = js("({ status: content ? 200 : 204, headers: { 'Content-Type': 'application/json' } })")
            js("Promise.resolve(new Response(content || null, options))")
        }
    }

    @AfterTest
    fun restoreFetch() {
        window.asDynamic().fetch = realFetch
    }

    private suspend fun call(answer: String = "", block: () -> Promise<Any?>): dynamic {
        this.answer = answer
        return block().await().asDynamic()
    }

    private val user = """{"id":"u1","handle":"ytest","displayName":"Y","avatarUrl":null}"""
    private val post = """{"id":"p1","author":$user,"content":"hi","createdAt":"2026-12-07T13:42:38.408Z"}"""

    @Test
    fun postsAndTheirFeedContext() = runTest {
        val states = call("""{"viewerId":"u1","posts":[$post],"hiddenIds":["p2"]}""") { PostsApiJs.states(arrayOf("p1", "p2")) }
        assertEquals("u1", states.viewerId)
        val repost = call("""{"reposts":1,"reposted":true,"repostAudience":"friends"}""") { PostsApiJs.repost("p1", "friends") }
        assertEquals("friends", repost.repostAudience)
        val poll = """{"title":"Q","options":[{"label":"a","votes":1}],"anonymous":false,"selectedOption":0}"""
        val results = call("""{"viewerId":null,"results":[{"id":"p1","poll":$poll}]}""") { PostsApiJs.pollResults(arrayOf("p1")) }
        assertNull(results.viewerId)
        assertEquals(1, results.results[0].poll.options[0].votes)
        val page = call("""{"posts":[$post],"nextCursor":null,"serverNow":"2026-12-07T13:42:38.408Z"}""") { PostsApiJs.replies("p1", "c") }
        assertEquals("2026-12-07T13:42:38.408Z", page.serverNow)
        assertEquals(
            listOf(
                "GET /api/posts/states?ids=p1%2Cp2",
                """PUT /api/posts/p1/repost {"audience":"friends"}""",
                "GET /api/posts/poll-results?ids=p1",
                "GET /api/posts/p1/replies?cursor=c",
            ),
            requests,
        )
    }

    @Test
    fun quotesSayWhetherTheyAreAvailable() = runTest {
        val quoted = """{"state":"available","post":{"id":"q1","author":$user,"createdAt":"2026-12-07T13:42:38.408Z"}}"""
        val withQuote = { quote: String -> """{"post":${post.dropLast(1)},"quote":$quote}}""" }
        assertEquals("available", call(withQuote(quoted)) { PostsApiJs.post("p1") }.quote.state)
        assertEquals("unavailable", call(withQuote("""{"state":"unavailable"}""")) { PostsApiJs.post("p1") }.quote.state)
    }

    @Test
    fun accountChangesOnlySendWhatChanged() = runTest {
        val saved = call("""{"handle":"ytest","displayName":"Y","bio":""}""") { AccountApiJs.updateProfile(js("({ bio: '' })")) }
        assertEquals("", saved.pronouns)
        assertEquals(true, call("""{"available":true}""") { AccountApiJs.handleAvailable("ytest") })
        assertEquals("/a", call("""{"avatarUrl":"/a"}""") { AccountApiJs.selectRecentAvatar("x.webp") })
        call { AccountApiJs.deleteAccount("ytest") }
        assertEquals(
            listOf(
                """PATCH /api/profiles/me {"bio":""}""",
                "GET /api/profiles/ytest/availability",
                "POST /api/avatars/recent/x.webp",
                """DELETE /api/profiles/me {"handle":"ytest"}""",
            ),
            requests,
        )
    }

    @Test
    fun linkedAccounts() = runTest {
        val live = call("""{"live":{"a":{"login":"A"}}}""") { LinkedAccountsApiJs.twitchLive(arrayOf("a", "b")) }
        assertEquals("""{"a":"A"}""", JSON.stringify(live))
        assertEquals("https://x.test/", call("""{"url":"https://x.test/"}""") { LinkedAccountsApiJs.connect("twitch", "profile") })
        val listed = call("""{"providers":[{"provider":"apple_music","configured":true,"connection":null}]}""") { LinkedAccountsApiJs.providers() }
        assertEquals("""[{"provider":"apple_music","configured":true,"connection":null}]""", JSON.stringify(listed))
        val page = call("""{"url":"https://dns.test/","provider":null}""") { LinkedAccountsApiJs.domainConnect("d1") }
        assertEquals("""{"url":"https://dns.test/","provider":null}""", JSON.stringify(page))
        assertEquals("GET /api/connections/twitch/live?handles=a%2Cb", requests[0])
        assertEquals("""POST /api/connections/twitch/connect {"returnTo":"profile"}""", requests[1])
        assertEquals("POST /api/domains/d1/domain-connect", requests[3])
    }

    @Test
    fun notifications() = runTest {
        val page = call(
            """{"notifications":[{"id":"n1","kind":"voice_chat_invite","actor":$user,"postId":"p1","preview":null,
                "createdAt":"2026-12-07T13:42:38.408Z","readAt":null}],"unreadCount":1,"nextCursor":null}""",
        ) { NotificationsApiJs.list(unread = true) }
        assertEquals("voice_chat_invite", page.notifications[0].kind)
        val muted = call("""{"mutedKinds":["dm_message"]}""") { NotificationSettingsApiJs.setEnabled("dm_message", false) }
        assertEquals("""["dm_message"]""", JSON.stringify(muted))
        call { NotificationSettingsApiJs.dismissPushPrompt() }
        assertEquals("""PATCH /api/notifications/preferences {"kind":"dm_message","enabled":false}""", requests[1])
        assertEquals("PUT /api/notifications/push/prompt-dismissal", requests[2])
    }

    @Test
    fun adventCelebrationsAndChangelog() = runTest {
        val year = call("""{"year":2026,"opened":[1]}""") { AdventApiJs.open(2026, 1) }
        assertEquals("""{"year":2026,"opened":[1]}""", JSON.stringify(year))
        val rewards = call("""{"rewards":[{"year":2026,"day":7,"enabled":false}]}""") { AdventApiJs.show(2026, 7, false) }
        assertNull(rewards[0].doorsOpened)
        assertEquals("left", call("""{"now":"2026-12-07T13:42:38.408Z","hatSide":"left"}""") { CelebrationsApiJs.today() }.hatSide)
        ChangelogApiJs.setBuild("web", "b1")
        assertEquals(true, call("""{"unseen":true}""") { ChangelogApiJs.unseen() })
        assertEquals(
            listOf(
                "POST /api/advent/2026/1",
                """PUT /api/advent/rewards/2026/7 {"enabled":false}""",
                "GET /api/celebrations",
                "GET /api/changelog/unseen?app=web&build=b1",
            ),
            requests,
        )
    }

    @Test
    fun reportsModerationLegalAndContact() = runTest {
        call("""{"status":"reported"}""") { ReportsApiJs.report(js("({ type: 'post', id: 'p1' })"), js("({ reason: 'spam', details: '' })")) }
        assertEquals("""POST /api/reports {"reason":"spam","details":"","target":{"type":"post","id":"p1"}}""", requests.last())
        val receipt = call("""{"reference":"r","receivedAt":"t","statusToken":"s"}""") {
            ReportsApiJs.reportPublicly(js("({ url: 'u', reason: 'illegal', details: 'd', goodFaith: true, legalGround: 'threats' })"))
        }
        assertEquals("s", receipt.statusToken)
        val notices = call("""{"decisions":[],"reportUpdates":[],"unseen":2}""") { ModerationApiJs.notices() }
        assertEquals(2, notices.unseen)
        call("""{"id":"a1"}""") { ModerationApiJs.appeal("d1", "please look again") }
        assertEquals("""POST /api/moderation/decisions/d1/appeal {"text":"please look again"}""", requests.last())
        call { ContactApiJs.send(js("({ message: 'hello there', email: 'a@example.com' })")) }
        assertEquals("""POST /api/contact {"message":"hello there","email":"a@example.com"}""", requests.last())
        val operator = call("""{"name":"Y","address":["S"],"email":"e","contacts":{"privacy":null,"abuse":"b"}}""") { LegalApiJs.operator() }
        assertEquals("b", operator.contacts.abuse)
        assertNull(operator.contacts.privacy)
    }

    @Test
    fun eventsInvitesAndVoiceChats() = runTest {
        val entry = call("""{"id":"s1","status":"pending","data":{"a":true,"b":"x"},"createdAt":"t","updatedAt":"t"}""") {
            EventsApiJs.submit("jam", js("({ a: true, b: 'x' })"))
        }
        assertEquals("""{"a":true,"b":"x"}""", JSON.stringify(entry.data))
        assertEquals("""POST /api/events/jam/my-submissions {"data":{"a":true,"b":"x"}}""", requests.last())
        assertEquals(1, call("""{"votesUsed":1,"votesRemaining":null}""") { EventsApiJs.vote("jam", "s1") }.votesUsed)
        assertEquals("PUT /api/events/jam/votes/s1", requests.last())
        assertEquals(false, call("""{"valid":false,"inviter":null}""") { InvitesApiJs.check("abc") }.valid)
        call { InvitesApiJs.redeem("abc") }
        assertEquals("""POST /api/invites/redeem {"code":"abc"}""", requests.last())
        assertEquals("x", call("""{"url":"w","token":"t","expiresAt":"x"}""") { VoiceChatsApiJs.join("p1") }.expiresAt)
        call { VoiceChatsApiJs.setWatching("p1", arrayOf("u1")) }
        assertEquals("""POST /api/voice-chats/p1/watching {"watching":["u1"]}""", requests.last())
        assertEquals(true, call("""{"blocking":true}""") { BlocksApiJs.block("ytest") }.blocking)
        assertEquals("PUT /api/blocks/ytest", requests.last())
    }

    @Test
    fun staffChangesKeepTheNullsThatMeanSomething() = runTest {
        val event = """{"now":"2026-12-24T00:00:00Z","event":{"id":"e1","slug":"snow","fields":[{"key":"a","type":"text"}]},"phase":"live"}"""
        val saved = call(event) {
            AdminEventsApiJs.update("e1", js("({ title: 'Snow', coverAssetId: null, tagline: undefined, fields: [{ key: 'a', label: 'A', type: 'text', required: false, help: null }] })"))
        }
        assertEquals("draft", call(event.replace("\"slug\"", "\"visibility\":\"draft\",\"slug\"")) { AdminEventsApiJs.detail("e1") }.event.visibility)
        assertNull(saved.event.cover)
        call(event) { AdminEventsApiJs.setStageOverride("e1", null) }
        call { AdminUsersApiJs.setInviteAllowance("u1", null) }
        assertEquals(
            listOf(
                """PATCH /api/admin/features/events/e1 {"title":"Snow","fields":[{"key":"a","label":"A","type":"text","required":false}],"coverAssetId":null}""",
                "GET /api/admin/features/events/e1",
                """PUT /api/admin/features/events/e1/override {"stageId":null}""",
                """PATCH /api/admin/users/u1/invites {"allowance":null}""",
            ),
            requests,
        )
    }

    @Test
    fun staffListsAndDecisions() = runTest {
        val ground = js("({ type: 'illegal', ref: 'threats', facts: 'f' })")
        val page = call("""{"posts":[],"hasNextPage":true}""") { AdminContentApiJs.posts(js("({ q: 'x', type: undefined, page: 2 })")) }
        assertEquals(true, page.hasNextPage)
        call { AdminContentApiJs.removeAttachment("p1", "images", ground, "i1") }
        call { AdminModerationApiJs.resolveReport("r1", js("({ decision: 'resolve', clearProfile: ['name'], ban: undefined })")) }
        val report = """{"id":"r1","targetType":"user","targetKey":"u1","reason":"spam","status":"open","createdAt":"2026-12-24T00:00:00Z",
            "snapshot":{"type":"user","handle":"kit"}}"""
        val reports = call("""{"reports":[$report]}""") { AdminModerationApiJs.reports(js("({})")) }
        assertEquals("user", reports.reports[0].snapshot.type)
        assertNull(reports.reports[0].note)
        assertEquals(
            listOf(
                "GET /api/admin/posts?q=x&page=2",
                """DELETE /api/admin/posts/p1/attachments/images/i1 {"ground":{"type":"illegal","ref":"threats","facts":"f"}}""",
                """POST /api/admin/reports/r1/resolve {"decision":"resolve","clearProfile":["name"]}""",
                "GET /api/admin/reports?page=1",
            ),
            requests,
        )
        assertEquals("/api/admin/activity/export?format=json&sort=oldest", AdminDashboardApiJs.activityExportUrl(js("({ sort: 'oldest' })"), "json"))
    }
}
