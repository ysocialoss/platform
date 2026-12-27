package cc.ysocial.android.post

import org.junit.Assert.assertEquals
import org.junit.Test

class FriendLikesTest {
    @Test
    fun countsTheLikersNotShown() {
        assertEquals(4, extraFriendLikes(total = 7, shown = 3))
        assertEquals(0, extraFriendLikes(total = 2, shown = 2))
    }

    @Test
    fun neverGoesBelowZero() {
        assertEquals(0, extraFriendLikes(total = 1, shown = 3))
    }
}
