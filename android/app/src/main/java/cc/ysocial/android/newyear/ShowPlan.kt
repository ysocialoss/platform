package cc.ysocial.android.newyear

import cc.ysocial.shared.contract.NewYearShow
import cc.ysocial.shared.contract.RocketExplosion
import cc.ysocial.shared.contract.ShowRocket
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.random.Random

/** Seconds until a figure has burned out. */
internal val RocketExplosion.seconds: Float
    get() = when (this) {
        RocketExplosion.BURST -> 2.6f
        RocketExplosion.WILLOW -> 4f
        RocketExplosion.HEART -> 3.4f
        RocketExplosion.CAT -> 3.9f
    }

/** Sizes are in dp, times in seconds. */
internal class Flyer(
    val rocket: ShowRocket,
    val own: Boolean,
    /** Where it hovers once it caught up, and how big it's drawn. */
    val x: Float,
    val y: Float,
    val scale: Float,
    /** When it enters from below, how long that takes, when its handle fades in and when it explodes. */
    val start: Float,
    val travel: Float,
    val label: Float,
    val boom: Float,
    /** Keeps rockets from swaying in step. */
    val seed: Float,
)

/** Who flies where and when. Everything after this is a function of time. */
internal class ShowPlan(val flyers: List<Flyer>, val ownBoom: Float, val end: Float) {
    companion object {
        const val OWN_START = 1.8f
        private const val FIRST_GUEST = 8f
        private const val TRAVEL = 9.5f

        fun of(show: NewYearShow, w: Float, h: Float, random: Random = Random): ShowPlan {
            val others = show.others
            val count = others.size
            val unit = (sqrt(w * h / (count + 2)) / 205f).coerceIn(0.42f, 1.15f)
            val spots = ArrayList<Pair<Float, Float>>()
            spots += w / 2 to h * 0.56f
            val edge = maxOf(30f, w * 0.06f)
            // Hearts and cats need room around them to be readable.
            val room = 0.25f * min(w, h)
            // Each takes the emptiest of a few random spots, with extra room around the viewer's own.
            for (guest in others) {
                val figure = guest.explosion == RocketExplosion.HEART || guest.explosion == RocketExplosion.CAT
                val left = if (figure) room * 1.2f else edge
                val top = if (figure) maxOf(h * 0.2f, room * 1.4f) else h * 0.2f
                val bottom = if (figure) min(h * 0.82f, h - room * 0.8f) else h * 0.82f
                spots += List(40) { left + random.nextFloat() * (w - left * 2) to top + random.nextFloat() * (bottom - top) }
                    .maxBy { (x, y) ->
                        var near = Float.MAX_VALUE
                        spots.forEachIndexed { index, (otherX, otherY) ->
                            near = min(near, hypot(otherX - x, (otherY - y) * 0.8f) * if (index == 0) 0.72f else 1f)
                        }
                        near
                    }
            }
            val joinGap = if (count == 0) 0f else min(5f, 34f / count)
            val boomGap = if (count == 0) 0f else min(2.3f, 25f / count)
            val lastArrival = if (count == 0) OWN_START + 10 else FIRST_GUEST + joinGap * (count - 1) + TRAVEL
            val firstBoom = lastArrival + 3
            val order = others.indices.shuffled(random)
            val guests = others.mapIndexed { index, guest ->
                val (x, y) = spots[index + 1]
                val start = FIRST_GUEST + index * joinGap + if (index == 0) 0f else (random.nextFloat() - 0.5f) * joinGap * 0.7f
                Flyer(
                    rocket = guest,
                    own = false,
                    x = x,
                    y = y,
                    scale = unit * (0.8f + random.nextFloat() * 0.25f),
                    start = start,
                    travel = TRAVEL * (0.9f + random.nextFloat() * 0.2f),
                    label = start + TRAVEL * 0.45f + random.nextFloat() * 1.8f,
                    boom = firstBoom + order[index] * boomGap + random.nextFloat() * boomGap * 0.6f,
                    seed = index * 1.7f,
                )
            }
            val ownBoom = firstBoom + count * boomGap + 2.4f
            val own = Flyer(
                rocket = show.own,
                own = true,
                x = spots[0].first,
                y = spots[0].second,
                scale = unit * if (count > 12) 1.45f else 1.25f,
                start = OWN_START,
                travel = 6f,
                label = OWN_START + 4,
                boom = ownBoom,
                seed = 0.4f,
            )
            // Last, so it's drawn in front.
            return ShowPlan(guests + own, ownBoom, ownBoom + show.own.explosion.seconds + 1.6f)
        }
    }
}
