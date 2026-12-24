package cc.ysocial.android.newyear

import android.graphics.Path
import android.graphics.PathMeasure
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cc.ysocial.android.R
import cc.ysocial.android.celebrations.animationsOff
import cc.ysocial.android.ui.theme.Inter
import cc.ysocial.shared.contract.RocketColor
import cc.ysocial.shared.contract.RocketLength
import cc.ysocial.shared.contract.RocketShape
import java.util.Calendar
import java.util.TimeZone
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random
import kotlinx.coroutines.delay

private val Length = 150.dp
private val Thickness = 46.dp
private val Ease = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
private val Night = Color(0xFF0B1A12)
private val Lights = listOf(Ink.Spark, Ink.Coral, Ink.Gold, Ink.Pink, Ink.Green).map(::Color)

// The server's clock is read again now and then, so no wait relies on an old one for long.
private const val LONGEST_WAIT_MS = 30_000L

/** The time by the server's clock. Wakes up only when the second changes. */
@Composable
private fun rememberMoment(newYear: NewYearController, clock: MidnightClock?): Moment {
    var moment by remember(clock) { mutableStateOf(clock?.at(newYear.nowMillis()) ?: Moment(MidnightPhase.Off)) }
    LaunchedEffect(clock) {
        while (clock != null) {
            moment = clock.at(newYear.nowMillis())
            if (moment.next == Long.MAX_VALUE) break
            delay(min(LONGEST_WAIT_MS, moment.next + 4))
        }
    }
    return moment
}

/**
 * The countdown at the side of the feed, turned by 90 degrees. At midnight it becomes the way into
 * the show. [active] is whether the feed can be seen.
 */
@Composable
fun MidnightPill(newYear: NewYearController, active: Boolean, modifier: Modifier = Modifier) {
    val season = newYear.season
    val clock = remember(season?.countdownFrom, season?.midnight, season?.until) { season?.let(MidnightClock::of) }
    val moment = rememberMoment(newYear, clock)
    // What it showed last stays while it leaves.
    var last by remember { mutableStateOf(clock to moment) }
    if (clock != null && moment.phase != MidnightPhase.Off) last = clock to moment
    AnimatedVisibility(
        visible = clock != null && moment.phase != MidnightPhase.Off,
        modifier = modifier,
        enter = fadeIn() + slideInHorizontally { it },
        exit = fadeOut() + slideOutHorizontally { it },
    ) {
        val (shownClock, shown) = last
        if (shownClock != null) Pill(newYear, shownClock, shown, active)
    }
}

@Composable
private fun Pill(newYear: NewYearController, clock: MidnightClock, moment: Moment, active: Boolean) {
    val confetti = LocalNewYearConfetti.current
    val place = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val before = remember { arrayOf(moment) }
    var turning by remember { mutableStateOf(false) }
    LaunchedEffect(moment) {
        val was = before[0]
        before[0] = moment
        // Only for those who watched it happen.
        if (moment.phase == MidnightPhase.Celebrate && was.phase == MidnightPhase.Countdown && was.left <= 3) {
            turning = true
            place[0]?.takeIf { active && it.isAttached }?.let { confetti?.throwFrom(it.boundsInRoot().center, like = false) }
        }
    }
    LaunchedEffect(turning) {
        if (!turning) return@LaunchedEffect
        delay(3600)
        turning = false
    }
    val ready = moment.phase == MidnightPhase.Celebrate && !turning
    val turn by animateFloatAsState(if (ready) 1f else 0f, tween(600, easing = Ease), label = "midnight")
    val color by animateColorAsState(if (ready) Color(Ink.Green) else Night, tween(700, easing = Ease), label = "midnightColor")
    val timeLeft = stringResource(R.string.new_year_countdown)
    // Turned on its side: laid out lying down, then rotated in a standing box.
    Box(Modifier.size(Thickness, Length).onGloballyPositioned { place[0] = it }) {
        Box(
            Modifier
                .requiredSize(Length, Thickness)
                .align(Alignment.Center)
                .graphicsLayer { rotationZ = 90f }
                .shadow(8.dp, CircleShape)
                .background(color, CircleShape)
                .clip(CircleShape)
                .clickable(
                    enabled = ready && !newYear.starting,
                    role = Role.Button,
                    onClick = newYear::startShow,
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (moment.phase == MidnightPhase.Countdown) Fuse(newYear, clock.midnight, running = active)
            if (turn < 1) {
                Box(
                    Modifier
                        .graphicsLayer {
                            alpha = 1 - turn
                            translationY = -16.dp.toPx() * turn
                            scaleX = 1 - 0.25f * turn
                            scaleY = scaleX
                        }
                        .clearAndSetSemantics { contentDescription = timeLeft },
                ) {
                    Digits(moment.left, if (moment.phase == MidnightPhase.Celebrate) yearOf(clock.midnight) else null)
                }
            }
            if (turn > 0) {
                Row(
                    Modifier.graphicsLayer {
                        alpha = turn
                        translationY = 16.dp.toPx() * (1 - turn)
                        scaleX = 0.75f + 0.25f * turn
                        scaleY = scaleX
                    },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    LittleRocket(newYear, Modifier.size(34.dp))
                    Text(stringResource(R.string.new_year_celebrate), style = digitStyle(18.dp), color = Color(0xFF062612))
                }
            }
        }
    }
}

private fun yearOf(midnight: Long): String =
    Calendar.getInstance(TimeZone.getTimeZone("Europe/Berlin")).apply { timeInMillis = midnight }.get(Calendar.YEAR).toString()

/** As big as the pill allows, whatever the phone's text size is. */
@Composable
private fun digitStyle(size: Dp) = with(LocalDensity.current) {
    TextStyle(fontFamily = Inter, fontWeight = FontWeight.ExtraBold, fontSize = size.toSp(), lineHeight = size.toSp(), fontFeatureSettings = "tnum")
}

@Composable
private fun Digits(left: Int, year: String?) {
    val last = year == null && left <= 10
    val short = year == null && left < 60
    // After midnight the four digits settle on the new year.
    val digits = year ?: ((left / 60).toString().padStart(2, '0') + (left % 60).toString().padStart(2, '0'))
    val grown by animateFloatAsState(if (last) 1.28f else if (short) 1.14f else 1f, tween(700, easing = Ease), label = "digits")
    val tone = if (last) Lights[left % Lights.size] else Color(Ink.Snow)
    Row(Modifier.graphicsLayer { scaleX = grown; scaleY = grown }) {
        Digit(digits[0], if (short) 0.dp else 17.dp, tone)
        Digit(digits[1], if (short) 0.dp else 17.dp, tone)
        Digit(':', if (short || year != null) 0.dp else 9.dp, tone)
        Digit(digits[2], if (last && left < 10) 0.dp else 17.dp, tone)
        Digit(digits[3], 17.dp, tone)
    }
}

@Composable
private fun Digit(value: Char, width: Dp, color: Color) {
    val shown by animateDpAsState(width, tween(700, easing = Ease), label = "digitWidth")
    if (shown == 0.dp) return
    AnimatedContent(
        targetState = value,
        transitionSpec = {
            val pop = spring<Float>(dampingRatio = 0.8f, stiffness = 260f)
            (slideInVertically { it * 3 / 4 } + fadeIn() + scaleIn(pop, initialScale = 0.7f))
                .togetherWith(slideOutVertically { -it * 3 / 4 } + fadeOut() + scaleOut(pop, targetScale = 0.7f))
        },
        contentAlignment = Alignment.Center,
        modifier = Modifier.width(shown).graphicsLayer { alpha = (shown / 9.dp).coerceIn(0f, 1f) },
        label = "digit",
    ) {
        Box(Modifier.width(shown), contentAlignment = Alignment.Center) {
            Text(it.toString(), style = digitStyle(27.dp), color = color, softWrap = false, maxLines = 1)
        }
    }
}

private class Ember(val vx: Float, val vy: Float, val color: Int, val born: Float)

/** A fuse around the pill. It burns down over the hour, and once more over the last minute. */
@Composable
private fun Fuse(newYear: NewYearController, midnight: Long, running: Boolean) {
    val still = animationsOff()
    val brush = remember { RocketBrush() }
    val rope = remember { strokePaint(2.5f, Ink.Gold) }
    val ash = remember { strokePaint(2.5f, 0x17FFFFFF) }
    val ember = remember { fillPaint() }
    val outline = remember {
        // Starts at the top left and runs clockwise.
        Path().apply {
            val inset = 5f
            val (w, h) = Length.value to Thickness.value
            val r = h / 2 - inset
            moveTo(inset + r, inset)
            lineTo(w - inset - r, inset)
            arcTo(w - inset - 2 * r, inset, w - inset, h - inset, -90f, 180f, false)
            lineTo(inset + r, h - inset)
            arcTo(inset, inset, inset + 2 * r, h - inset, 90f, 180f, false)
            close()
        }
    }
    val measure = remember { PathMeasure(outline, false) }
    val burning = remember { Path() }
    val tip = remember { FloatArray(2) }
    val embers = remember { ArrayList<Ember>() }
    // Glides to where it belongs, also when the last minute lights it again.
    val shown = remember { floatArrayOf(-1f) }
    var frame by remember { mutableLongStateOf(0L) }
    LaunchedEffect(running, still) {
        var last = 0L
        while (running) {
            // 30 frames are plenty for a spark.
            withFrameNanos { now ->
                if (now - last < 30_000_000L) return@withFrameNanos
                val seconds = min(0.05f, (now - last) / 1e9f)
                last = now
                val left = (midnight - newYear.nowMillis()).coerceAtLeast(0) / 1000f
                val want = if (left > 60) left / 3600 else left / 60
                shown[0] = if (shown[0] < 0 || still) want else shown[0] + (want - shown[0]) * min(1f, seconds * 5)
                val heat = heatAt(left)
                val time = now / 1e9f % 1000
                embers.removeAll { time - it.born !in 0f..0.6f }
                if (!still && Random.nextFloat() < seconds * 34 * heat) {
                    val angle = Random.nextFloat() * 6.283f
                    embers += Ember(cos(angle) * 26 * heat, sin(angle) * 26 * heat - 8, EmberTones.random(), time)
                }
                frame = now
            }
            if (still) delay(1000)
        }
    }
    Canvas(Modifier.fillMaxSize()) {
        val now = frame
        if (shown[0] < 0) return@Canvas
        val time = now / 1e9f % 1000
        val heat = heatAt((midnight - newYear.nowMillis()).coerceAtLeast(0) / 1000f)
        scale(density, Offset.Zero) {
            drawIntoCanvas { canvas ->
                val c = canvas.nativeCanvas
                c.drawPath(outline, ash)
                val length = measure.length * shown[0].coerceIn(0f, 1f)
                burning.rewind()
                measure.getSegment(0f, length, burning, true)
                c.drawPath(burning, rope)
                measure.getPosTan(length, tip, null)
                embers.forEach {
                    val age = time - it.born
                    ember.color = it.color
                    ember.alpha = ((1 - age / 0.6f).coerceIn(0f, 1f) * 255).toInt()
                    c.drawCircle(tip[0] + it.vx * age, tip[1] + it.vy * age, 1.3f, ember)
                }
                ember.color = Ink.Spark
                ember.alpha = 64
                c.drawCircle(tip[0], tip[1], 8 * heat, ember)
                c.save()
                c.rotate(if (still) 0f else time * 190 % 360, tip[0], tip[1])
                brush.star(c, tip[0], tip[1], (7 + sin(time * 22) * 1.6f) * heat, Ink.Spark)
                c.rotate(45f, tip[0], tip[1])
                brush.star(c, tip[0], tip[1], 4.5f * heat, -1)
                c.restore()
            }
        }
    }
}

private val EmberTones = listOf(Ink.Spark, Ink.Gold, Ink.Coral)
private fun heatAt(secondsLeft: Float) = if (secondsLeft <= 10) 1.7f else if (secondsLeft <= 60) 1.25f else 1f

/** The viewer's rocket in small, or a plain one. */
@Composable
private fun LittleRocket(newYear: NewYearController, modifier: Modifier) {
    val rocket = (newYear.mine?.rocket ?: DefaultRocket.copy(color = RocketColor.WHITE, shape = RocketShape.CLASSIC)).copy(length = RocketLength.SHORT)
    val density = LocalDensity.current.density
    val picture = remember(rocket, density) { RocketPicture(rocket, density) }
    val brush = remember { RocketBrush() }
    Canvas(modifier) {
        drawIntoCanvas { brush.rocket(it.nativeCanvas, picture, size.width * 0.36f, size.height * 0.76f, size.width / 66, t = 0f, tilt = 0.62f) }
    }
}
