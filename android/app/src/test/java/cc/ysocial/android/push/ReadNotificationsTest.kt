package cc.ysocial.android.push

import org.junit.Assert.assertEquals
import org.junit.Test

class ReadNotificationsTest {
    private val shown = listOf(
        ShownNotification("a", "social"),
        ShownNotification("b", "social"),
        ShownNotification("/messages/1", "msg"),
        ShownNotification("/messages/1", "call"),
        ShownNotification(null, "social"),
    )

    @Test
    fun clearsOnlyWhatWasRead() {
        assertEquals(listOf("b"), tagsToClear(shown, "social", setOf("b", "c")))
        assertEquals(emptyList<String>(), tagsToClear(shown, "social", emptySet()))
    }

    @Test
    fun clearsAllOfOneKindWhenNothingIsUnread() {
        assertEquals(listOf("a", "b"), tagsToClear(shown, "social", null))
        assertEquals(listOf("/messages/1"), tagsToClear(shown, "msg", null))
    }
}
