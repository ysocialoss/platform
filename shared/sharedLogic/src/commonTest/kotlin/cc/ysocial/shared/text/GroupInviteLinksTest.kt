package cc.ysocial.shared.text

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class GroupInviteLinksTest {
    private val hosts = setOf("ysocial.cc", "localhost:3000")
    private val id = "0b6f1c2e-1111-4222-8333-123456789abc"
    private val other = "0b6f1c2e-1111-4222-8333-123456789abd"

    @Test
    fun readsOwnInviteLinksOnly() {
        assertEquals(id, GroupInviteLinks.idOf("https://ysocial.cc/messages/invite/${id.uppercase()}?x=1", hosts))
        assertEquals(id, GroupInviteLinks.idOf(GroupInviteLinks.url("http://localhost:3000/", id), hosts))
        assertNull(GroupInviteLinks.idOf("https://example.com/messages/invite/$id", hosts))
        assertNull(GroupInviteLinks.idOf("https://a@ysocial.cc/messages/invite/$id", hosts))
        assertNull(GroupInviteLinks.idOf("https://ysocial.cc/messages/invite/nope", hosts))
        assertNull(GroupInviteLinks.idOf("https://ysocial.cc/messages/$id", hosts))
    }

    @Test
    fun takesInviteLinksOutOfText() {
        assertEquals(InviteText("", listOf(id)), GroupInviteLinks.extract("https://ysocial.cc/messages/invite/$id", hosts))
        assertEquals(
            InviteText("Join us here today", listOf(id)),
            GroupInviteLinks.extract("Join us ysocial.cc/messages/invite/$id here today", hosts),
        )
        assertEquals(
            InviteText("First\nLast", listOf(id, other)),
            GroupInviteLinks.extract(
                "First\nhttps://ysocial.cc/messages/invite/$id\n<https://ysocial.cc/messages/invite/$other>\nLast",
                hosts,
            ),
        )
    }

    @Test
    fun leavesOtherTextAlone() {
        val text = "See  https://ysocial.cc/posts/$id\n\n  indented"
        assertEquals(InviteText(text, emptyList()), GroupInviteLinks.extract(text, hosts))
    }
}
