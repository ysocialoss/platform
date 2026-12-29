package cc.ysocial.android.home

import org.junit.Assert.assertEquals
import org.junit.Test

class UnreadAboveTest {
    private val order = listOf("new1", "moved", "new2", "new3", "old")
    private val unread = setOf("new1", "new2", "new3")

    @Test
    fun readingBelowTheNewPostsKeepsThemAll() = assertEquals(unread, unreadAbove("old", order, unread))

    @Test
    fun aSeenPostAndThoseBelowItNoLongerCount() = assertEquals(setOf("new1"), unreadAbove("new2", order, unread))

    @Test
    fun aMovedPostLeavesTheNewOnesAboveIt() = assertEquals(setOf("new1"), unreadAbove("moved", order, unread))

    @Test
    fun theNewestPostClearsTheCount() = assertEquals(emptySet<String>(), unreadAbove("new1", order, unread))

    @Test
    fun aPostOutsideTheFeedChangesNothing() = assertEquals(unread, unreadAbove("sending", order, unread))
}
