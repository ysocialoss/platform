package cc.ysocial.android.newyear

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.nativeCanvas
import cc.ysocial.android.celebrations.animationsOff
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/** One piece. Its flight is a function of time, in dp and seconds. */
private class Piece(val kind: Int, index: Int, count: Int, like: Boolean) {
    private val angle = (index.toFloat() / count) * 2 * PI.toFloat() + Random.nextFloat() * 0.5f
    private val speed = if (like) 90 + Random.nextFloat() * 90 else 160 + Random.nextFloat() * 620
    private val vx = cos(angle) * speed
    private val vy = sin(angle) * speed - if (like) 45 else 330
    private val drag = if (like) 3.2f else 1.7f
    private val fall = if (like) 190f else 420f
    private val turn = Random.nextFloat() * 360
    private val spin = (Random.nextFloat() - 0.5f) * if (like) 340 else 520
    private val flip = Random.nextFloat() * 7
    private val flutter = 3 + Random.nextFloat() * 5
    private val size = if (like) 0.5f + Random.nextFloat() * 0.25f else 0.8f + Random.nextFloat() * 0.5f
    val life = if (like) 0.8f + Random.nextFloat() * 0.5f else 3 + Random.nextFloat() * 2

    fun draw(brush: ConfettiBrush, canvas: android.graphics.Canvas, at: Offset, age: Float) {
        if (age >= life) return
        // Slowed down by the air, and pulled down at the same time.
        val slowed = (1 - exp(-drag * age)) / drag
        val x = at.x + vx * slowed + sin(age * 5 + flip) * 3 * size
        val y = at.y + vy * slowed + fall / drag * (age - slowed)
        brush.draw(
            canvas, kind, x, y,
            scale = size * (0.3f + age * 7).coerceAtMost(1f),
            degrees = turn + spin * age,
            flip = cos(flip + age * flutter) * 0.75f + 0.25f,
            alpha = ((life - age) / 0.35f).coerceIn(0f, 1f),
        )
    }
}

private class Throw(val at: Offset, like: Boolean) {
    private val first = Random.nextInt(ConfettiKinds)
    val pieces = (if (like) 13 else 110).let { count -> List(count) { Piece(first + it, it, count, like) } }
    val life = pieces.maxOf { it.life }
    var began = 0L
}

/** The New Year's Eve confetti, thrown from anywhere on the screen. Costs nothing while there is none. */
class NewYearConfetti {
    private val thrown = mutableStateListOf<Throw>()

    /** [at] is in the pixels of the root. */
    fun throwFrom(at: Offset, like: Boolean) {
        // Whoever taps quickly doesn't need all of them at once.
        if (thrown.size >= MOST) thrown.removeAt(0)
        thrown += Throw(at, like)
    }

    @Composable
    fun Layer(modifier: Modifier = Modifier) {
        if (thrown.isEmpty()) return
        val still = animationsOff()
        val brush = remember { ConfettiBrush() }
        var frame by remember { mutableLongStateOf(0L) }
        LaunchedEffect(Unit) {
            if (still) thrown.clear()
            while (thrown.isNotEmpty()) {
                withFrameNanos { now ->
                    thrown.forEach { if (it.began == 0L) it.began = now }
                    thrown.removeAll { (now - it.began) / 1e9f > it.life }
                    frame = now
                }
            }
        }
        Canvas(modifier.fillMaxSize()) {
            val now = frame
            scale(density, Offset.Zero) {
                drawIntoCanvas { canvas ->
                    thrown.forEach { burst ->
                        if (burst.began == 0L) return@forEach
                        val age = (now - burst.began) / 1e9f
                        burst.pieces.forEach { it.draw(brush, canvas.nativeCanvas, burst.at / density, age) }
                    }
                }
            }
        }
    }

    private companion object {
        const val MOST = 6
    }
}

/** Null in previews. */
val LocalNewYearConfetti = staticCompositionLocalOf<NewYearConfetti?> { null }
