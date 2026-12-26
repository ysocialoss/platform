package cc.ysocial.shared.api

import cc.ysocial.shared.contract.EventFieldType
import cc.ysocial.shared.contract.EventPhase
import cc.ysocial.shared.contract.EventStageKind
import cc.ysocial.shared.contract.LegalCategory
import cc.ysocial.shared.contract.ReportReason
import cc.ysocial.shared.contract.RepostAudience
import cc.ysocial.shared.network.HttpClientFactory
import cc.ysocial.shared.network.MediaUrl
import cc.ysocial.shared.network.RetryPolicy
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive

/** The routes the clients used to call on their own: what is sent, and what is read from the answer. */
class MigratedApisTest {

    private val requests = mutableListOf<String>()
    private val headers = mutableListOf<String?>()

    /** Answers every request with [answer] and notes `METHOD path?query body`. */
    private fun client(answer: String = "", header: String? = null): HttpClient = HttpClientFactory.create(
        "https://api.example.com",
        MockEngine { request ->
            val query = request.url.encodedQuery.let { if (it.isEmpty()) "" else "?$it" }
            requests += "${request.method.value} ${request.url.encodedPath}$query ${request.body.toByteArray().decodeToString()}".trim()
            headers += header?.let { request.headers[it] }
            respond(
                answer,
                if (answer.isEmpty()) HttpStatusCode.NoContent else HttpStatusCode.OK,
                headersOf(HttpHeaders.ContentType, "application/json"),
            )
        },
        RetryPolicy(baseDelayMs = 0),
    )

    @Test
    fun changelogIsScopedToTheBuild() = runTest {
        val build = ChangelogBuild("web", "m1 x")
        ChangelogApi(client("""{"releases": [], "nextCursor": null}"""), build).page("2026-12-01T00:00:00.000Z")
        assertTrue(ChangelogApi(client("""{"unseen": true}"""), build).unseen())
        ChangelogApi(client("""{"releases": []}""")).page()
        ChangelogApi(client(), build).markSeen()
        assertEquals("GET /api/changelog?app=web&build=m1+x&before=2026-12-01T00%3A00%3A00.000Z", requests[0])
        assertEquals("GET /api/changelog/unseen?app=web&build=m1+x", requests[1])
        assertEquals("GET /api/changelog", requests[2])
        assertEquals("PUT /api/changelog/seen", requests[3])
    }

    @Test
    fun publicReportsSendOnlyWhatIsFilledIn() = runTest {
        val api = ReportsApi(client("""{"reference": "r1", "receivedAt": "2026-12-24T00:00:00Z", "statusToken": "t"}"""))
        val receipt = api.reportPublicly(
            PublicReportInput(" https://ysocial.cc/p/1 ", ReportReason.Spam, " Selling followers ", LegalCategory.Fraud, name = " Kit ", email = " "),
        )
        assertEquals("t", receipt.statusToken)
        assertEquals(
            """POST /api/reports/public {"url":"https://ysocial.cc/p/1","reason":"spam","details":"Selling followers","goodFaith":true,"name":"Kit"}""",
            requests.single(),
        )
    }

    @Test
    fun reportReasonsAndStatus() = runTest {
        val reasons = ReportsApi(client("""{"reasons": ["spam", "brand_new", "other"], "maxContextMessages": 5}""")).reasons()
        assertEquals(listOf(ReportReason.Spam, ReportReason.Other), reasons.reasons)
        val status = ReportsApi(
            client("""{"reference": "r1", "targetType": "post", "reason": "spam", "status": "resolved", "actionTaken": true, "resolvedAt": null, "receivedAt": "2026-12-24T00:00:00Z"}"""),
        ).status("a/b")
        assertTrue(status.actionTaken)
        assertEquals(listOf("GET /api/reports/reasons", "GET /api/reports/status/a%2Fb"), requests)
    }

    @Test
    fun moderationDecisionKeepsWhatClientsShow() = runTest {
        val decision = ModerationApi(
            client(
                """{"id": "d1", "action": "remove_post", "targetType": "post", "targetKey": "p1", "excerpt": "x", "groundType": "terms",
                    "groundRef": "5.2", "facts": "f", "seenAt": null, "reversedAt": null, "createdAt": "2026-12-24T00:00:00Z",
                    "appeal": {"id": "a1", "text": "please", "status": "open", "staffNote": null, "resolvedAt": null, "createdAt": "2026-12-24T01:00:00Z"},
                    "appealDeadline": "2027-06-24T00:00:00Z", "canAppeal": true}""",
            ),
        ).decision("d1")
        assertEquals("p1", decision.targetKey)
        assertEquals("please", decision.appeal?.text)
        assertEquals("GET /api/moderation/decisions/d1", requests.single())
    }

    @Test
    fun legalAndContact() = runTest {
        val operator = LegalApi(
            client("""{"name": "Y", "address": ["A 1", "Berlin"], "email": "y@example.com", "hashMatching": true, "contacts": {"privacy": null, "abuse": "a@example.com"}}"""),
        ).operator()
        assertEquals(listOf("A 1", "Berlin"), operator.address)
        assertNull(operator.contacts.privacy)
        val terms = LegalApi(
            client("""{"version": "2026-12-02", "clauses": [{"id": "5.2", "title": "Harassment"}], "legalCategories": ["fraud", "newer"]}"""),
        ).terms()
        assertEquals(listOf(LegalCategory.Fraud), terms.legalCategories)
        ContactApi(client()).send(ContactInput(" Hello there, team ", name = " ", email = "k@example.com", website = ""))
        assertEquals(
            listOf(
                "GET /api/legal/operator",
                "GET /api/legal/terms",
                """POST /api/contact {"message":"Hello there, team","email":"k@example.com"}""",
            ),
            requests,
        )
    }

    @Test
    fun postRoutes() = runTest {
        val poll = """{"title": "T", "options": [{"label": "a", "votes": 1}, {"label": "b", "votes": 0}], "anonymous": false, "selectedOption": 0}"""
        val results = PostsApi(client("""{"viewerId": "u1", "results": [{"id": "p1", "poll": $poll}, {"id": "p2"}]}""")).pollResults(listOf("p1", "p2"))
        assertEquals("u1", results.viewerId)
        assertEquals(listOf("p1"), results.results.map { it.id })
        PostsApi(client("""{"posts": [], "nextCursor": null}""")).replies("p1", "c")
        val friends = PostsApi(client("""{"reposts": 0, "reposted": true, "repostAudience": "friends"}""")).repost("p1", RepostAudience.Friends)
        assertEquals("friends", friends.repostAudience)
        assertFailsWith<IllegalArgumentException> { PostsApi(client()).pollResults(emptyList()) }
        assertEquals(
            listOf(
                "GET /api/posts/poll-results?ids=p1%2Cp2",
                "GET /api/posts/p1/replies?cursor=c",
                """PUT /api/posts/p1/repost {"audience":"friends"}""",
            ),
            requests,
        )
    }

    @Test
    fun quotingTellsWhereThePostWasSeen() = runTest {
        val post = """{"post": {"id": "n", "author": {"id": "u", "handle": "kit", "displayName": "Kit", "avatarUrl": null}, "createdAt": "2026-12-24T00:00:00Z"}}"""
        val api = PostsApi(client(post, header = "X-Feed-Context")) { "for_you 3 $it" }
        api.publish(PostInput("hi", quotedPostId = "q1"))
        api.publish(PostInput("hi"))
        assertEquals(listOf("for_you 3 q1", null), headers)
    }

    @Test
    fun notificationRoutes() = runTest {
        NotificationsApi(client("""{"notifications": [], "unreadCount": 0, "nextCursor": null}""")).list("c", unread = true)
        val push = NotificationSettingsApi(client("""{"publicKey": null, "subscribed": false, "promptDismissed": true, "hideContent": false}""")).pushConfig()
        assertTrue(push.promptDismissed)
        NotificationSettingsApi(client()).dismissPushPrompt()
        assertEquals(
            listOf(
                "GET /api/notifications?unread=true&extendedKinds=true&voiceChats=true&cursor=c",
                "GET /api/notifications/push",
                "PUT /api/notifications/push/prompt-dismissal",
            ),
            requests,
        )
    }

    @Test
    fun linkedAccountRoutes() = runTest {
        LinkedAccountsApi(client("""{"url": "https://discord.com/x"}""")).connect(ConnectionProvider.Discord, ConnectReturn.Profile)
        val page = LinkedAccountsApi(client("""{"url": "https://dns.example/x", "provider": "Example DNS"}""")).domainConnectPage("d1")
        assertEquals("Example DNS", page.provider)
        val github = LinkedAccountsApi(client("""{"github": {"login": "kit", "contributionCount": 12, "displayOnProfile": true}}""")).refreshGithub()
        assertEquals(12, github?.contributionCount)
        assertEquals(
            listOf(
                """POST /api/connections/discord/connect {"returnTo":"profile"}""",
                "POST /api/domains/d1/domain-connect",
                "POST /api/github/refresh",
            ),
            requests,
        )
    }

    @Test
    fun profileChangesSendOnlyWhatIsSet() = runTest {
        AccountApi(client("""{"handle": "kit", "displayName": "Kit", "bio": "", "pronouns": ""}""")).updateProfile(ProfileChanges(bio = ""))
        assertEquals("""PATCH /api/profiles/me {"bio":""}""", requests.single())
    }

    @Test
    fun eventDetail() = runTest {
        val detail = EventsApi(
            client(
                """{"now": "2026-12-24T00:00:00.000Z", "event": {"id": "e1", "slug": "snow", "title": "Snow", "visibility": "published",
                    "settings": {"maxSubmissionsPerUser": 2, "votesPerUser": null, "showLiveCounts": true, "anonymize": false, "requireReview": true, "minAccountAgeDays": 3},
                    "fields": [{"key": "pic", "label": "Picture", "type": "image", "required": true}, {"key": "ok", "label": "OK", "type": "checkbox", "required": false}],
                    "cover": null, "coverSquare": null, "resultsPublished": false},
                    "stages": [{"id": "s1", "kind": "submission", "title": "Enter", "blurb": "", "startsAt": "2026-12-20T00:00:00.000Z", "endsAt": "2026-12-28T00:00:00.000Z"}],
                    "currentStageId": "s1", "nextStageId": null, "overridden": false, "phase": "live", "galleryOpen": false,
                    "viewer": {"signedIn": true, "votesUsed": 0, "votesRemaining": 3, "submissions": [{"id": "x", "status": "pending",
                    "data": {"pic": "i1", "ok": true}, "feedback": null, "createdAt": "2026-12-24T00:00:00.000Z", "updatedAt": "2026-12-24T00:00:00.000Z",
                    "images": [{"id": "i1", "width": 10, "height": 20, "blurhash": null}]}]}}""",
            ),
        ).detail("snow")
        assertEquals(EventPhase.Live, detail.phase)
        assertEquals(EventStageKind.Submission, detail.currentStage?.kind)
        assertNull(detail.nextStage)
        assertEquals(listOf(EventFieldType.Image, EventFieldType.Checkbox), detail.event.fields.map { it.type })
        assertEquals(mapOf("pic" to JsonPrimitive("i1"), "ok" to JsonPrimitive(true)), detail.viewer.submissions.single().data)
        assertEquals("GET /api/events/snow", requests.single())
    }

    @Test
    fun eventWrites() = runTest {
        val own = """{"id": "x", "status": "pending", "data": {}, "feedback": null, "createdAt": "2026-12-24T00:00:00Z", "updatedAt": "2026-12-24T00:00:00Z", "images": []}"""
        val data = mapOf("name" to JsonPrimitive("Kit"), "ok" to JsonPrimitive(false))
        EventsApi(client(own)).submit("snow", data)
        EventsApi(client(own)).update("snow", "x", data)
        EventsApi(client()).withdraw("snow", "x")
        assertEquals(2, EventsApi(client("""{"votesUsed": 1, "votesRemaining": 2}""")).vote("snow", "y").votesRemaining)
        EventsApi(client("""{"votesUsed": 0, "votesRemaining": null}""")).unvote("snow", "y")
        EventsApi(client("""{"id": "i1", "width": 1, "height": 1, "blurhash": null}""", header = "X-Post-Image-Name"))
            .uploadImage("snow", "png".encodeToByteArray(), "ä b.png")
        EventsApi(client()).discardImage("snow", "i1")
        assertEquals(
            listOf(
                """POST /api/events/snow/my-submissions {"data":{"name":"Kit","ok":false}}""",
                """PUT /api/events/snow/my-submissions/x {"data":{"name":"Kit","ok":false}}""",
                "DELETE /api/events/snow/my-submissions/x",
                "PUT /api/events/snow/votes/y",
                "DELETE /api/events/snow/votes/y",
                "POST /api/events/snow/submission-images png",
                "DELETE /api/events/snow/submission-images/i1",
            ),
            requests,
        )
        assertEquals("%C3%A4%20b.png", headers[5])
    }

    @Test
    fun eventReads() = runTest {
        val list = EventsApi(
            client("""{"now": "2026-12-24T00:00:00Z", "events": [{"slug": "a", "title": "A", "phase": "ended", "stage": null}, {"title": "No slug", "phase": "live"}]}"""),
        ).list()
        assertEquals(listOf("a"), list.events.map { it.slug })
        val item = """"id": "x", "data": {}, "images": [], "author": null, "votes": null, "voted": false, "own": true"""
        assertTrue(EventsApi(client("""{"page": 2, "pageSize": 20, "total": 21, "submissions": [{$item}]}""")).gallery("a", 2).submissions.single().own)
        assertEquals(1, EventsApi(client("""{"publishedAt": "2026-12-24T00:00:00Z", "results": [{$item, "place": 1, "note": "wow"}]}""")).results("a").results.single().place)
        assertEquals(listOf("GET /api/events", "GET /api/events/a/submissions?page=2", "GET /api/events/a/results"), requests)
    }

    @Test
    fun mediaUrls() {
        val base = "https://api.example.com/"
        assertEquals("https://api.example.com/api/avatars/a.png", MediaUrl.avatar(base, "a.png"))
        assertEquals("https://api.example.com/api/banners/a.webp", MediaUrl.banner(base, "a.webp"))
        assertEquals("https://api.example.com/api/voices/a.ogg", MediaUrl.voice(base, "a.ogg"))
        assertEquals("/api/profiles/badge-icons/bug-hunter", MediaUrl.badgeIcon("", "bug-hunter"))
        assertEquals("/api/domains/icon/example.org", MediaUrl.domainIcon("", "example.org"))
        assertEquals("/api/events/snow/assets/i1", MediaUrl.eventAsset("", "snow", "i1"))
        assertEquals("/api/events/snow/images/i1", MediaUrl.eventImage("", "snow", "i1"))
        assertEquals("/api/og/posts/p1.png", MediaUrl.postCard("", "p1"))
        assertEquals("/api/og/profiles/kit.png", MediaUrl.profileCard("", "kit"))
        assertEquals("/api/og/events/snow.png", MediaUrl.eventCard("", "snow"))
        assertEquals("/api/og/posts/p1", MediaUrl.postMeta("", "p1"))
        assertEquals("/api/og/profiles/kit", MediaUrl.profileMeta("", "kit"))
        assertEquals("/api/og/events/snow", MediaUrl.eventMeta("", "snow"))
    }

    @Test
    fun eventKindsNewerThanTheClientDontFailTheEvent() = runTest {
        val detail = EventsApi(
            client(
                """{"now": "2026-12-01T00:00:00.000Z", "phase": "paused", "event": {"id": "e1", "slug": "jam",
                    "fields": [{"key": "a", "type": "color"}]},
                    "stages": [{"id": "s1", "kind": "raffle", "startsAt": "2026-12-01T00:00:00.000Z", "endsAt": "2026-12-02T00:00:00.000Z"}]}""",
            ),
        ).detail("jam")
        assertEquals(EventPhase.Ended, detail.phase)
        assertEquals(EventStageKind.Info, detail.stages.single().kind)
        assertEquals(EventFieldType.Text, detail.event.fields.single().type)
    }
}
