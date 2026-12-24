package cc.ysocial.android.newyear

import cc.ysocial.shared.contract.NewYear
import kotlin.time.Instant

enum class MidnightPhase { Off, Countdown, Celebrate }

/** What's shown now: [left] seconds to go, and [next] milliseconds until this changes. */
data class Moment(val phase: MidnightPhase, val left: Int = 0, val next: Long = Long.MAX_VALUE)

/** The countdown and the turn of the year, in milliseconds. */
data class MidnightClock(val from: Long, val midnight: Long, val until: Long) {
    fun at(now: Long): Moment = when {
        now < from -> Moment(MidnightPhase.Off, next = from - now)
        now < midnight -> {
            val rest = midnight - now
            Moment(MidnightPhase.Countdown, left = ((rest + 999) / 1000).toInt(), next = (rest % 1000).let { if (it == 0L) 1000 else it })
        }
        now < until -> Moment(MidnightPhase.Celebrate, next = until - now)
        else -> Moment(MidnightPhase.Off)
    }

    companion object {
        fun of(season: NewYear): MidnightClock? {
            val (from, midnight, until) = listOf(season.countdownFrom, season.midnight, season.until)
                .map { Instant.parseOrNull(it)?.toEpochMilliseconds() ?: return null }
            return MidnightClock(from, midnight, until)
        }
    }
}
