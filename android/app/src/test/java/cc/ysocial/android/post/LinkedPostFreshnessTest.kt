package cc.ysocial.android.post

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkedPostFreshnessTest {
    @Test
    fun neverLoadedIsStale() {
        assertTrue(isStale(loadedAt = null, now = 1_000, maxAgeMs = Long.MAX_VALUE))
    }

    @Test
    fun staleOnceItReachesTheMaxAge() {
        assertFalse(isStale(loadedAt = 1_000, now = 60_999, maxAgeMs = 60_000))
        assertTrue(isStale(loadedAt = 1_000, now = 61_000, maxAgeMs = 60_000))
    }
}
