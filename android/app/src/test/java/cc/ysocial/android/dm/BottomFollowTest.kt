package cc.ysocial.android.dm

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BottomFollowTest {
    @Test
    fun scrollingUpStopsFollowing() {
        assertFalse(followsAfter(scrolledUp = 40f, following = true, atBottom = false))
    }

    @Test
    fun scrollingBackToTheBottomFollowsAgain() {
        assertTrue(followsAfter(scrolledUp = -40f, following = false, atBottom = true))
        assertFalse(followsAfter(scrolledUp = -40f, following = false, atBottom = false))
    }

    @Test
    fun movingTowardsTheBottomNeverStopsFollowing() {
        assertTrue(followsAfter(scrolledUp = -5f, following = true, atBottom = false))
        assertTrue(followsAfter(scrolledUp = 0f, following = true, atBottom = false))
    }

    @Test
    fun aSmallNudgeAtTheBottomKeepsFollowing() {
        assertTrue(followsAfter(scrolledUp = 10f, following = true, atBottom = true))
    }
}
