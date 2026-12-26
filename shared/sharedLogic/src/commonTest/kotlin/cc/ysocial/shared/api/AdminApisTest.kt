package cc.ysocial.shared.api

import cc.ysocial.shared.api.admin.AdminContentApi
import cc.ysocial.shared.api.admin.AdminDashboardApi
import cc.ysocial.shared.api.admin.AdminEventsApi
import cc.ysocial.shared.api.admin.AdminEventsApi.EventChanges
import cc.ysocial.shared.api.admin.AdminModerationApi
import cc.ysocial.shared.api.admin.AdminUsersApi
import cc.ysocial.shared.contract.ActivityQuery
import cc.ysocial.shared.contract.AdminGround
import cc.ysocial.shared.contract.AdminPostQuery
import cc.ysocial.shared.contract.AdminReportQuery
import cc.ysocial.shared.contract.AdminRole
import cc.ysocial.shared.contract.BannerCrop
import cc.ysocial.shared.contract.ChangelogCategory
import cc.ysocial.shared.contract.ChangelogDraft
import cc.ysocial.shared.contract.EventField
import cc.ysocial.shared.contract.EventFieldType
import cc.ysocial.shared.contract.EventReview
import cc.ysocial.shared.contract.EventSettings
import cc.ysocial.shared.contract.EventStageInput
import cc.ysocial.shared.contract.EventStageKind
import cc.ysocial.shared.contract.EventSubmissionStatus
import cc.ysocial.shared.contract.ProfileBadge
import cc.ysocial.shared.contract.ReleaseInput
import cc.ysocial.shared.contract.ReportResolution
import cc.ysocial.shared.contract.ReportSnapshot
import cc.ysocial.shared.contract.SafetyIncidentChange
import cc.ysocial.shared.contract.WinnerInput
import cc.ysocial.shared.contract.WinnersInput
import cc.ysocial.shared.network.ApiError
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
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.test.runTest

/** The staff API: what is sent, and what is read from the answer. */
class AdminApisTest {

    private val requests = mutableListOf<String>()
    private val types = mutableListOf<String?>()

    private fun client(answer: String = "", status: HttpStatusCode? = null): HttpClient = HttpClientFactory.create(
        "https://api.example.com",
        MockEngine { request ->
            val query = request.url.encodedQuery.let { if (it.isEmpty()) "" else "?$it" }
            val path = request.url.encodedPath.removePrefix("/api/admin/")
            requests += "${request.method.value} $path$query ${request.body.toByteArray().decodeToString()}".trim()
            types += request.body.contentType?.toString()
            respond(
                answer,
                status ?: if (answer.isEmpty()) HttpStatusCode.NoContent else HttpStatusCode.OK,
                headersOf(HttpHeaders.ContentType, "application/json"),
            )
        },
        RetryPolicy(baseDelayMs = 0),
    )

    private val ground = AdminGround(AdminGround.Type.Terms, "5.2", "Insults")
    private val groundJson = """{"type":"terms","ref":"5.2","facts":"Insults"}"""
    private val user = """"id":"u1","name":"Kit","handle":"@kit","joined":"2026-12-24T00:00:00Z","avatarUrl":null,"role":"user""""
    private val post = """"id":"p1","authorId":"u1","author":"@kit","content":"hi","time":"2026-12-24T00:00:00Z""""

    private fun assertRequests(vararg expected: String) = assertEquals(expected.toList(), requests)

    @Test
    fun usersAreRead() = runTest {
        val badge = """{"id":"b1","key":"og","label":"OG","icon":null,"tooltip":"Early","rare":false}"""
        val page = AdminUsersApi(
            client(
                """{"users":[{$user,"bio":"","pronouns":"","badges":[$badge],"github":{"login":"kit","contributionCount":null},
                "canEditRole":true,"cnsStatus":{"status":"limited","restrictions":["dm"],"reasonCode":null,"automated":true,
                "since":null,"expiresAt":null},"bannedAt":null,"banReason":null}],"hasNextPage":true,"canEditProfiles":true}""",
            ),
        ).users("ki t", 2)
        assertEquals(ProfileBadge.Key.Og, page.users.single().badges.single().key)
        assertEquals(listOf("dm"), page.users.single().cnsStatus?.restrictions)
        val detail = AdminUsersApi(
            client(
                """{"kind":"user",$user,"bio":"","badges":[],"colour":"#a1B2c3","updatedAt":"2026-12-24T00:00:00Z",
                "bannerCrop":{"x":0,"y":0.25,"width":1,"height":0.5},
                "invites":{"allowance":3,"override":null,"used":1,"remaining":2,"invitedBy":{"id":"u2","handle":"mo"}}}""",
            ),
        ).user("u1")
        assertEquals("mo", detail.invites?.invitedBy?.handle)
        assertEquals(0.25, detail.bannerCrop?.y)
        AdminUsersApi(client("""{"users":[{$user}],"hasNextPage":false,"canApprove":true}""")).waitlist()
        assertRequests("GET users?q=ki+t&page=2", "GET user/u1", "GET waitlist?q=&page=1")
    }

    @Test
    fun aColourThatIsNoneIsRefused() = runTest {
        val api = AdminUsersApi(client("""{$user,"colour":"red;x","updatedAt":"2026-12-24T00:00:00Z"}"""))
        assertEquals("unexpected_response", assertFailsWith<ApiError> { api.user("u1") }.code)
    }

    @Test
    fun accountsAreModerated() = runTest {
        val api = AdminUsersApi(client())
        api.ban("u1", "Spam", ground)
        api.unban("u1")
        api.remove("u1")
        api.setInviteAllowance("u1", 5)
        api.setInviteAllowance("u1", null)
        api.approve("u1")
        assertRequests(
            """PATCH users/u1/account {"action":"ban","reason":"Spam","ground":$groundJson}""",
            """PATCH users/u1/account {"action":"unban"}""",
            """PATCH users/u1/account {"action":"remove"}""",
            """PATCH users/u1/invites {"allowance":5}""",
            """PATCH users/u1/invites {"allowance":null}""",
            "POST waitlist/u1/approve",
        )
    }

    @Test
    fun profilesAreChanged() = runTest {
        val one = AdminUsersApi(client("{$user}"))
        one.updateProfile("u1", AdminUsersApi.ProfileChange.ClearBio, ground)
        one.updateProfile("u1", AdminUsersApi.ProfileChange.Pronouns(""))
        val many = AdminUsersApi(client("""{"users":[{"id":"u1","name":"Kit","bio":"b"}]}"""))
        assertEquals("Kit", many.setNames(listOf("u1"), "Kit").single().name)
        many.setBios(listOf("u1"), "b")
        val roles = AdminUsersApi(client("""{"users":[{"id":"u1","role":"moderator"}]}"""))
        assertEquals(AdminRole.Moderator, roles.setRoles(listOf("u1"), AdminRole.Moderator).single().role)
        assertRequests(
            """PATCH users/u1/profile {"action":"clearBio","ground":$groundJson}""",
            """PATCH users/u1/profile {"action":"changePronouns","value":""}""",
            """PATCH users/profiles {"ids":["u1"],"action":"changeName","value":"Kit"}""",
            """PATCH users/profiles {"ids":["u1"],"action":"changeBio","value":"b"}""",
            """PATCH users/roles {"ids":["u1"],"role":"moderator"}""",
        )
    }

    @Test
    fun profileImagesAreReplaced() = runTest {
        val api = AdminUsersApi(client("""{"url":"/api/avatars/a.png"}"""))
        assertEquals("/api/avatars/a.png", api.replaceAvatar("u1", "png".encodeToByteArray(), "image/png"))
        api.replaceBanner("u1", "gif".encodeToByteArray(), "image/gif", BannerCrop(0.0, 0.25, 1.0, 0.5))
        assertEquals("PUT users/u1/profile/avatar png", requests[0])
        assertEquals(true, requests[1].startsWith("PUT users/u1/profile/banner?crop=%7B%22x%22%3A0"))
        assertEquals(listOf<String?>("image/png", "image/gif"), types)
    }

    @Test
    fun badgesAreGivenAndTaken() = runTest {
        val one = AdminUsersApi(client("""{"badges":[]}"""))
        one.addBadge("u1", ProfileBadge.Key.EventWinner, "Snow 2026")
        one.removeBadge("u1", "b1")
        val many = AdminUsersApi(client("""{"users":[{"id":"u1","badges":[]}],"skipped":1}"""))
        assertEquals(1, many.addBadges(listOf("u1"), ProfileBadge.Key.BugHunter).skipped)
        many.removeBadges(listOf("u1"), ProfileBadge.Key.Og)
        val options = AdminUsersApi(client("""{"presets":[{"key":"og","label":"OG","tooltip":"Early","rare":false}]}"""))
        assertEquals("OG", options.badgeOptions().presets.single().label)
        assertRequests(
            """PATCH users/u1/badges {"action":"add","key":"event-winner","tooltip":"Snow 2026"}""",
            """PATCH users/u1/badges {"action":"remove","id":"b1"}""",
            """PATCH users/badges {"ids":["u1"],"action":"add","key":"bug-hunter"}""",
            """PATCH users/badges {"ids":["u1"],"action":"remove","key":"og"}""",
            "GET badge-options",
        )
    }

    @Test
    fun postsAreReadAndModerated() = runTest {
        val song = """{"id":3135556,"title":"T","artist":"A","coverMd5":null}"""
        val gif = """{"url":"/easter-egg.gif","title":"Egg"}"""
        val list = AdminContentApi(
            client("""{"posts":[{$post,"kind":"Reply","gif":$gif,"song":$song,"voiceUrl":"/api/voices/a.ogg","voiceKind":"voice"}],"hasNextPage":false}"""),
        ).posts(AdminPostQuery(q = "a b", type = "reply", authorId = "u1", page = 3))
        assertEquals(3135556, list.posts.single().song?.id)
        val detail = AdminContentApi(client("""{$post,"kind":"post","type":"Post","canRemove":true,"parentId":null}""")).post("p1")
        assertEquals("Post", detail.type)
        val api = AdminContentApi(client())
        api.edit("p1", "new", ground)
        api.hide("p1", ground)
        api.unhide("p1")
        api.remove("p1", ground)
        api.uploadImage("p1", "a".encodeToByteArray(), "ä.png")
        api.uploadImage("p1", "a".encodeToByteArray(), replacing = "i1")
        api.removeAttachment("p1", AdminContentApi.Attachment.Gif, ground)
        api.removeAttachment("p1", AdminContentApi.Attachment.Images, ground, "i1")
        assertRequests(
            "GET posts?q=a+b&type=reply&authorId=u1&page=3",
            "GET post/p1",
            """PATCH posts/p1 {"content":"new","ground":$groundJson}""",
            """PATCH posts/p1/visibility {"hidden":true,"ground":$groundJson}""",
            """PATCH posts/p1/visibility {"hidden":false}""",
            """DELETE posts/p1 {"ground":$groundJson}""",
            "POST posts/p1/attachments/images a",
            "POST posts/p1/attachments/images/i1 a",
            """DELETE posts/p1/attachments/gif {"ground":$groundJson}""",
            """DELETE posts/p1/attachments/images/i1 {"ground":$groundJson}""",
        )
    }

    @Test
    fun aGifFromAnywhereElseIsRefused() = runTest {
        val api = AdminContentApi(client("""{"posts":[{$post,"kind":"Post","gif":{"url":"javascript:x","title":""}}]}"""))
        assertFailsWith<ApiError> { api.posts() }
    }

    @Test
    fun flagsAreHandled() = runTest {
        val flag = """{"id":"f1","uploaderId":"u1","handle":"kit","filename":null,"confidence":97.5,"createdAt":"2026-12-24T00:00:00Z"}"""
        assertEquals(97.5, AdminContentApi(client("""{"flags":[$flag],"hasNextPage":false,"canRemove":true}""")).flags(2).flags.single().confidence)
        AdminContentApi(client()).removeFlag("f1")
        assertEquals("n1", AdminContentApi(client("""{"incident":"n1"}""")).reportSuspectedAbuse("f1").incident)
        assertRequests("GET flags?page=2", "DELETE flags/f1", "POST safety/flags/f1/suspected-csam")
    }

    private val report = """"id":"r1","reporterId":null,"reporterHandle":"","targetType":"message","targetKey":"m1","targetHandle":"mo",
        "reason":"harassment","details":"","status":"open","createdAt":"2026-12-24T00:00:00Z","openOnTarget":2"""
    private val messages = """{"type":"message","peerHandle":"mo","messages":[{"id":"m1","senderId":"u2","senderHandle":"mo","text":"x",
        "createdAt":"2026-12-24T00:00:00Z","reported":true}]}"""

    @Test
    fun reportsAreReadWithTheirSnapshot() = runTest {
        val page = AdminModerationApi(client("""{"reports":[{$report,"snapshot":$messages}],"hasNextPage":false,"canResolve":true,"canAct":false}"""))
            .reports(AdminReportQuery(status = "all", sort = "most_reported"))
        assertEquals("x", assertIs<ReportSnapshot.Message>(page.reports.single().snapshot).messages.single().text)
        val account = """{"type":"user","handle":"mo","displayName":"Mo","bio":"","pronouns":"","avatarUrl":null,"bannerUrl":null}"""
        val target = """{"exists":true,"owner":{"id":"u2","handle":"mo","role":"user","bannedAt":null,"banReason":null},"ownerReports":{"total":4,"actioned":1}}"""
        val detail = AdminModerationApi(client("""{$report,"snapshot":$account,"related":[],"target":$target,"canBan":true}""")).report("r1")
        assertIs<ReportSnapshot.User>(detail.snapshot)
        assertEquals(4, detail.target.ownerReports.total)
        assertEquals(7, AdminModerationApi(client("""{"open":7}""")).reportSummary().open)
        assertRequests("GET reports?status=all&sort=most_reported&page=1", "GET reports/r1", "GET reports/summary")
    }

    @Test
    fun reportsAreResolved() = runTest {
        val api = AdminModerationApi(client())
        api.resolveReport("r1", ReportResolution(ReportResolution.Decision.Dismiss))
        api.resolveReport(
            "r1",
            ReportResolution(
                ReportResolution.Decision.Resolve,
                note = "n",
                removeContent = false,
                clearProfile = listOf(ReportResolution.ProfilePart.Bio),
                ban = ReportResolution.Ban("Spam"),
                ground = ground,
            ),
        )
        api.escalateReport("r1", "Police", "")
        api.reopenReport("r1")
        assertRequests(
            """POST reports/r1/resolve {"decision":"dismiss"}""",
            """POST reports/r1/resolve {"decision":"resolve","note":"n","removeContent":false,"clearProfile":["bio"],"ban":{"reason":"Spam"},"ground":$groundJson}""",
            """POST reports/r1/escalate {"authority":"Police","reference":""}""",
            "POST reports/r1/reopen",
        )
    }

    @Test
    fun appealsIncidentsAndContact() = runTest {
        val decision = """{"id":"d1","action":"ban","targetType":"user","targetKey":"u1","excerpt":"","groundType":"illegal","groundRef":"threats",
            "facts":"f","decidedByHandle":null,"decidedById":null,"automatedDecision":true,"createdAt":"2026-12-24T00:00:00Z"}"""
        val appeal = """{"id":"a1","text":"t","status":"open","staffNote":null,"createdAt":"2026-12-24T00:00:00Z","userHandle":"kit","decision":$decision}"""
        assertEquals("threats", AdminModerationApi(client("""{"appeals":[$appeal]}""")).appeals().appeals.single().decision.groundRef)
        val incident = """{"id":"n1","userId":null,"handle":"","surface":"flag","provider":"staff_review","matchId":null,"sha256":"00","mime":"image/avif",
            "size":12,"ip":null,"hold":false,"createdAt":"2026-12-24T00:00:00Z"}"""
        assertEquals(12, AdminModerationApi(client("""{"incidents":[$incident]}""")).incidents().incidents.single().size)
        val message = """{"id":"c1","name":null,"email":null,"message":"hi","handledAt":null,"handledByHandle":null,"createdAt":"2026-12-24T00:00:00Z"}"""
        assertEquals("hi", AdminModerationApi(client("""{"messages":[$message]}""")).contactMessages().messages.single().message)
        val api = AdminModerationApi(client())
        api.resolveAppeal("a1", reversed = true, note = "ok")
        api.updateIncident("n1", SafetyIncidentChange(hold = true, note = ""))
        api.setContactHandled("c1", true)
        api.removeContactMessage("c1")
        assertRequests(
            "GET appeals?status=open",
            "GET safety/incidents",
            "GET contact",
            """POST appeals/a1/resolve {"outcome":"reversed","note":"ok"}""",
            """PATCH safety/incidents/n1 {"hold":true,"note":""}""",
            """PATCH contact/c1 {"handled":true}""",
            "DELETE contact/c1",
        )
    }

    @Test
    fun voiceChatsAreReadAndEnded() = runTest {
        val chat = """{"postId":"p1","title":"T","audience":"friends","participantCount":2,"startedAt":"2026-12-24T00:00:00Z","endedAt":null,"hidden":false,
            "host":{"id":"u1","handle":"kit","name":"Kit"}}"""
        val server = """{"status":"ok","checkedAt":"2026-12-24T00:00:00Z","latencyMs":3.5,"rooms":null}"""
        val chats = AdminModerationApi(client("""{"available":true,"server":$server,"maxParticipants":20,"live":[$chat],"recent":[]}""")).voiceChats()
        assertEquals("kit", chats.live.single().host.handle)
        assertNull(chats.server.rooms)
        AdminModerationApi(client()).endVoiceChat("p1")
        assertRequests("GET voice-chats", "POST voice-chats/p1/end")
    }

    @Test
    fun theDashboardIsRead() = runTest {
        AdminDashboardApi(client()).session()
        val overview = AdminDashboardApi(
            client("""{"metrics":[{"label":"Users","value":"5","detail":""}],"recentUsers":[{$user}],"recentPosts":[{$post,"kind":"Post"}]}"""),
        ).overview("kit")
        assertEquals("@kit", overview.recentUsers.single().handle)
        val queues = AdminDashboardApi(client("""{"role":"moderator","reports":3,"appeals":0,"waitlist":1,"flags":0,"contact":null,"safety":null}""")).queues()
        assertNull(queues.contact)
        assertRequests("GET session", "GET overview?q=kit", "GET queues")
    }

    @Test
    fun readsAreNotRetried() = runTest {
        val api = AdminDashboardApi(client("""{"error":"unavailable"}""", HttpStatusCode.ServiceUnavailable))
        assertEquals(503, assertFailsWith<ApiError> { api.queues() }.status)
        assertEquals(1, requests.size)
    }

    @Test
    fun activityIsFilteredAndExported() = runTest {
        val query = ActivityQuery(q = "a b", action = "banUser,unbanUser", from = "2026-12-01T00:00:00.000Z", page = 2, pageSize = 50)
        val entry = """{"id":"e1","actorId":"u1","actorHandle":"kit","targetId":"u2","targetHandle":"mo","action":"banUser","detail":null,"createdAt":"2026-12-24T00:00:00Z"}"""
        assertEquals(1, AdminDashboardApi(client("""{"entries":[$entry],"hasNextPage":false,"total":1,"pageSize":50}""")).activity(query).total)
        val facets = AdminDashboardApi(
            client("""{"actions":[{"action":"banUser","count":1}],"actors":[{"id":"u1","handle":"kit","count":1}],
                "totals":{"total":1,"last24h":1,"last7d":1,"last30d":1,"first":null},"byDay":[{"day":"2026-12-24","count":1}]}"""),
        ).activityFacets()
        assertEquals("2026-12-24", facets.byDay.single().day)
        val filters = "q=a+b&action=banUser%2CunbanUser&from=2026-12-01T00%3A00%3A00.000Z"
        assertRequests("GET activity?$filters&page=2&pageSize=50", "GET activity/facets")
        assertEquals("/api/admin/activity/export?format=csv&$filters", AdminDashboardApi.activityExportUrl("", query, "csv"))
    }

    @Test
    fun aSectionTheServerCouldNotReadIsEmpty() = runTest {
        val runtime = """{"node":"v24","platform":"linux/x64","pid":1,"environment":"test","startedAt":"2026-12-24T00:00:00Z","uptimeSeconds":5,"draining":false,
            "memory":{"rss":5000000000,"heapUsed":1,"heapTotal":1,"external":1},"eventLoopMs":{"mean":0,"p99":10.5,"max":12},
            "host":{"cores":4,"load":[0.5,1,2],"memoryTotal":16000000000,"memoryFree":1},"liveStreams":{"open":0,"max":10}}"""
        val feed = """{"events":1,"events24h":1,"trackedUsers7d":1,"personalizationOff":0,"byType24h":[{"type":"open","count":1}],"eventsByDay":[]}"""
        val failed = """{"error":true}"""
        val status = AdminDashboardApi(
            client(
                """{"generatedAt":"2026-12-24T00:00:00Z","services":{"r2":{"status":"ok","checkedAt":"2026-12-24T00:00:00Z","latencyMs":12}},
                "runtime":$runtime,"configured":{"github":true},"database":$failed,"queues":$failed,"community":$failed,"moderation":$failed,"feed":$feed}""",
            ),
        ).system()
        assertNull(status.database.data)
        assertEquals(1, assertNotNull(status.feed?.data).events)
        assertEquals(5_000_000_000, status.runtime.memory.rss)
        val again = HttpClientFactory.json.encodeToString(cc.ysocial.shared.contract.SystemStatus.serializer(), status)
        assertEquals(true, """"database":{"error":true}""" in again && """"feed":{"events":1""" in again)
    }

    @Test
    fun theChangelogIsEditedAndReleased() = runTest {
        val entry = """{"id":"e1","app":"web-admin","category":"fixed","title":"T","body":"","publishedAt":null,"createdAt":"2026-12-24T00:00:00Z","releaseId":null,"releaseTag":null}"""
        assertEquals("web-admin", AdminDashboardApi(client("""{"unreleased":[$entry],"released":[]}""")).changelog().unreleased.single().app)
        AdminDashboardApi(client("""{"entries":[$entry]}""")).unreleasedChangelog("web")
        AdminDashboardApi(client("""{"id":"e1"}""")).createChangelogEntry(ChangelogDraft("web", ChangelogCategory.New, "T"))
        AdminDashboardApi(client()).updateChangelogEntry("e1", ChangelogDraft("web", ChangelogCategory.New, "T"))
        AdminDashboardApi(client()).removeChangelogEntry("e1")
        assertNull(AdminDashboardApi(client("""{"web":"abc","android":null}""")).liveBuilds().android)
        val api = AdminDashboardApi(client("""{"id":"r1","entries":1}"""))
        api.release(ReleaseInput("api", "v1", listOf("e1")))
        api.release(ReleaseInput("web", "v1", listOf("e1"), "abc"))
        val draft = """{"app":"web","category":"new","title":"T","body":""}"""
        assertRequests(
            "GET changelog",
            "GET changelog/unreleased?app=web",
            "POST changelog $draft",
            "PATCH changelog/e1 $draft",
            "DELETE changelog/e1",
            "GET changelog/builds",
            """POST changelog/releases {"app":"api","tag":"v1","entryIds":["e1"]}""",
            """POST changelog/releases {"app":"web","tag":"v1","entryIds":["e1"],"build":"abc"}""",
        )
    }

    @Test
    fun featuresAndTheInviteDefault() = runTest {
        assertEquals("events", AdminDashboardApi(client("""{"features":[{"id":"events","title":"Events","description":""}]}""")).features().features.single().id)
        val api = AdminDashboardApi(client("""{"allowance":3,"standard":3,"changed":false,"customUsers":0,"followingUsers":9,"canEdit":true}"""))
        assertEquals(9, api.inviteDefault().followingUsers)
        api.setInviteDefault(null)
        assertRequests("GET features", "GET features/invites", """PUT features/invites {"allowance":null}""")
    }

    private val stage = """{"id":"s1","kind":"voting","title":"Vote","blurb":"","startsAt":"2026-12-24T00:00:00Z","endsAt":"2026-12-25T00:00:00Z"}"""
    private val event = """{"now":"2026-12-24T00:00:00Z","canEdit":true,"event":{"id":"e1","slug":"snow","title":"Snow","visibility":"draft",
        "settings":{"maxSubmissionsPerUser":1,"votesPerUser":null,"showLiveCounts":false,"anonymize":false,"requireReview":true,"minAccountAgeDays":0},
        "fields":[],"cover":null,"coverSquare":null,"resultsPublished":false},"stages":[$stage],"currentStageId":"s1","nextStageId":null,
        "overridden":false,"phase":"live","submissionCount":2,"pendingCount":1}"""

    @Test
    fun eventsAreEdited() = runTest {
        val api = AdminEventsApi(client(event))
        assertEquals("draft", api.detail("e1").event.visibility)
        api.create("snow", "Snow")
        val settings = EventSettings(maxSubmissionsPerUser = 1, votesPerUser = null, requireReview = true)
        val fields = listOf(EventField("link", "Link", EventFieldType.Url, required = false))
        api.update("e1", EventChanges(title = "Snow", settings = settings, fields = fields, cover = EventChanges.Cover(null)))
        api.update("e1", EventChanges(coverSquare = EventChanges.Cover("i1")))
        api.saveStages("e1", listOf(EventStageInput(null, EventStageKind.Info, "I", "", "2026-12-24T00:00:00Z", "2026-12-25T00:00:00Z")))
        api.setStageOverride("e1", null)
        api.setStageOverride("e1", "s1")
        assertRequests(
            "GET features/events/e1",
            """POST features/events {"slug":"snow","title":"Snow"}""",
            """PATCH features/events/e1 {"title":"Snow","settings":{"maxSubmissionsPerUser":1,"votesPerUser":null,"showLiveCounts":false,""" +
                """"anonymize":false,"requireReview":true,"minAccountAgeDays":0},"fields":[{"key":"link","label":"Link","type":"url","required":false}],"coverAssetId":null}""",
            """PATCH features/events/e1 {"coverSquareAssetId":"i1"}""",
            """PUT features/events/e1/stages {"stages":[{"kind":"info","title":"I","blurb":"","startsAt":"2026-12-24T00:00:00Z","endsAt":"2026-12-25T00:00:00Z"}]}""",
            """PUT features/events/e1/override {"stageId":null}""",
            """PUT features/events/e1/override {"stageId":"s1"}""",
        )
    }

    @Test
    fun eventsAreListedAndRemoved() = runTest {
        val summary = """{"id":"e1","slug":"snow","title":"Snow","visibility":"archived","phase":"ended","stageTitle":null,"submissionCount":0,"pendingCount":0,"resultsPublished":true}"""
        assertEquals(true, AdminEventsApi(client("""{"canEdit":true,"events":[$summary]}""")).list().events.single().resultsPublished)
        AdminEventsApi(client()).remove("e1")
        assertEquals("s1", AdminEventsApi(client("""{"stages":[$stage],"currentStageId":"s1","nextStageId":null,"overridden":true,"phase":"live"}""")).stages("e1").currentStageId)
        assertEquals("i1", AdminEventsApi(client("""{"id":"i1","width":1,"height":2,"blurhash":null}""")).uploadImage("e1", "a".encodeToByteArray(), "a.png").id)
        assertRequests("GET features/events", "DELETE features/events/e1", "GET features/events/e1/stages", "POST features/events/e1/assets a")
    }

    @Test
    fun entriesAreReviewedAndRanked() = runTest {
        val entry = """"id":"x1","data":{"link":"https://a.example","ok":true},"images":[],"author":{"id":"u1","handle":"kit"},"votes":4"""
        val submission = """{$entry,"status":"pending","reviewNote":null,"feedback":null,"reviewedAt":null,"createdAt":"2026-12-24T00:00:00Z","updatedAt":"2026-12-24T00:00:00Z"}"""
        val page = AdminEventsApi(client("""{"page":2,"pageSize":25,"total":26,"submissions":[$submission]}""")).submissions("e1", "pending", 2)
        assertEquals("kit", page.submissions.single().author?.handle)
        AdminEventsApi(client()).review("e1", "x1", EventReview(EventSubmissionStatus.Rejected, feedback = "No"))
        val ranked = """{$entry,"place":1,"note":null}"""
        assertEquals(1, AdminEventsApi(client("""{"canEdit":true,"resultsPublishedAt":null,"submissions":[$ranked]}""")).ranking("e1").submissions.single().place)
        AdminEventsApi(client("""{"skippedBadges":0,"submissions":[$ranked]}"""))
            .publishWinners("e1", WinnersInput(listOf(WinnerInput("x1", 1)), badgeMaxPlace = 3))
        AdminEventsApi(client()).unpublishWinners("e1")
        assertRequests(
            "GET features/events/e1/submissions?page=2&status=pending",
            """PATCH features/events/e1/submissions/x1 {"status":"rejected","feedback":"No"}""",
            "GET features/events/e1/winners",
            """POST features/events/e1/winners {"results":[{"submissionId":"x1","place":1}],"badgeMaxPlace":3}""",
            "DELETE features/events/e1/winners",
        )
    }

    @Test
    fun staffImages() {
        assertEquals("/api/admin/post-images/i1", MediaUrl.adminPostImage("", "i1"))
        assertEquals("/api/admin/flags/f1/image", MediaUrl.adminFlagImage("", "f1"))
        assertEquals("/api/admin/features/events/e1/assets/i1", MediaUrl.adminEventAsset("", "e1", "i1"))
        assertEquals("/api/admin/features/events/e1/submissions/x1/images/i1", MediaUrl.adminEventImage("", "e1", "x1", "i1"))
    }
}
