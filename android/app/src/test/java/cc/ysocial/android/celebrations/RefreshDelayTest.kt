package cc.ysocial.android.celebrations

import org.junit.Assert.assertEquals
import org.junit.Test

class RefreshDelayTest {

    @Test
    fun waitsForAnUpcomingChange() {
        assertEquals(10_500, refreshDelay(untilChange = 10_000, spread = 500))
        assertEquals(REFRESH_MS, refreshDelay(untilChange = REFRESH_MS * 2, spread = 500))
    }

    @Test
    fun backsOffWhenTheChangeHasAlreadyPassed() {
        assertEquals(REFRESH_MS, refreshDelay(untilChange = 0, spread = 100))
        assertEquals(REFRESH_MS, refreshDelay(untilChange = -60_000, spread = 100))
    }
}
