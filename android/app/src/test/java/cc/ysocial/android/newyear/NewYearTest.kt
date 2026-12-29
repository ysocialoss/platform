package cc.ysocial.android.newyear

import cc.ysocial.shared.contract.NewYear
import cc.ysocial.shared.contract.NewYearShow
import cc.ysocial.shared.contract.RocketExplosion
import cc.ysocial.shared.contract.ShowRocket
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NewYearTest {

    private val clock = MidnightClock.of(
        NewYear(countdownFrom = "2026-12-31T22:00:00.000Z", midnight = "2026-12-31T23:00:00.000Z", until = "2027-01-01T23:00:00.000Z"),
    )!!

    @Test
    fun theCountdownRunsForAnHourAndTurnsIntoTheCelebration() {
        assertEquals(Moment(MidnightPhase.Off, next = 1000), clock.at(clock.from - 1000))
        assertEquals(Moment(MidnightPhase.Countdown, left = 3600, next = 1000), clock.at(clock.from))
        assertEquals(Moment(MidnightPhase.Countdown, left = 1, next = 750), clock.at(clock.midnight - 750))
        assertEquals(MidnightPhase.Celebrate, clock.at(clock.midnight).phase)
        assertEquals(MidnightPhase.Off, clock.at(clock.until).phase)
    }

    @Test
    fun everyoneArrivesAndExplodesTheViewerLast() {
        for ((count, w, h) in listOf(Triple(0, 360f, 640f), Triple(1, 411f, 891f), Triple(39, 411f, 891f), Triple(39, 1280f, 800f))) {
            val others = List(count) { ShowRocket("user_$it", DefaultRocket, if (it % 9 == 0) RocketExplosion.CAT else RocketExplosion.BURST) }
            val plan = ShowPlan.of(NewYearShow(ShowRocket("me", DefaultRocket, RocketExplosion.HEART), others), w, h, Random(1))
            assertEquals(count + 1, plan.flyers.size)
            assertTrue(plan.flyers.last().own)
            plan.flyers.forEach {
                assertTrue(it.x > 0 && it.x < w && it.y > 0 && it.y < h)
                assertTrue(it.start + it.travel < it.boom && it.label < it.boom)
                assertTrue(it.own || it.boom < plan.ownBoom)
            }
            assertTrue(plan.end < 120)
        }
    }
}
