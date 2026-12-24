package cc.ysocial.android.newyear

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import cc.ysocial.android.R
import cc.ysocial.android.celebrations.animationsOff
import cc.ysocial.android.ui.theme.Inter
import cc.ysocial.shared.contract.NewYearShow
import com.composables.icons.lucide.R as LucideR
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

private val SizeOwn = 16.sp
private val SizeGuest = 13.sp
private val Sky = Brush.verticalGradient(listOf(Color(0xFF070B16), Color(0xFF0F1D2B)))

private fun smooth(from: Float, to: Float, value: Float): Float {
    val k = ((value - from) / (to - from)).coerceIn(0f, 1f)
    return k * k * (3 - 2 * k)
}

/** The app fades to night, and the rockets of the viewer and the people here fly through it. */
@Composable
fun NewYearShowOverlay(newYear: NewYearController) {
    val show = newYear.show ?: return
    var leaving by remember(show) { mutableStateOf(false) }
    val night = remember(show) { Animatable(0f) }
    LaunchedEffect(show, leaving) {
        if (!leaving) {
            night.animateTo(1f, tween(1500))
        } else {
            night.animateTo(0f, tween(1200))
            newYear.endShow()
        }
    }
    BackHandler { leaving = true }
    AwakeAndDark()
    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer { alpha = night.value }
            .background(Sky)
            // Nothing below can be touched meanwhile.
            .pointerInput(Unit) {
                awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } }
            },
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            // Turning the phone doesn't start it again: places are kept as shares of the screen.
            val plan = remember(show) { Planned(ShowPlan.of(show, maxWidth.value, maxHeight.value), maxWidth.value, maxHeight.value) }
            Flight(plan, onEnd = { leaving = true })
        }
        IconButton({ leaving = true }, Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(8.dp)) {
            Icon(painterResource(LucideR.drawable.lucide_ic_x), stringResource(R.string.close), tint = Color.White.copy(alpha = 0.55f))
        }
    }
}

/** Keeps the screen on, and the status bar readable on the night sky. */
@Composable
private fun AwakeAndDark() {
    val view = LocalView.current
    val window = LocalActivity.current?.window
    DisposableEffect(view, window) {
        val bars = window?.let { WindowCompat.getInsetsController(it, view) }
        val status = bars?.isAppearanceLightStatusBars
        val navigation = bars?.isAppearanceLightNavigationBars
        val awake = view.keepScreenOn
        view.keepScreenOn = true
        bars?.isAppearanceLightStatusBars = false
        bars?.isAppearanceLightNavigationBars = false
        onDispose {
            view.keepScreenOn = awake
            if (status != null) bars.isAppearanceLightStatusBars = status
            if (navigation != null) bars.isAppearanceLightNavigationBars = navigation
        }
    }
}

private class Planned(val show: ShowPlan, val w: Float, val h: Float)

private class Layer(val depth: Float, count: Int) {
    val x = FloatArray(count) { Random.nextFloat() }
    val y = FloatArray(count) { Random.nextFloat() }
    val lines = FloatArray(count * 4)
}

@Composable
private fun Flight(planned: Planned, onEnd: () -> Unit) {
    val plan = planned.show
    val calm = if (animationsOff()) 0.12f else 1f
    val density = LocalDensity.current.density
    val measurer = rememberTextMeasurer(cacheSize = 0)
    val names = remember(plan) {
        plan.flyers.map {
            val style = TextStyle(Color.White, fontFamily = Inter, fontWeight = FontWeight.SemiBold, shadow = Shadow(Color(0xCC080D18), blurRadius = 6f))
            measurer.measure("@${it.rocket.handle}", style.copy(fontSize = if (it.own) SizeOwn else SizeGuest), maxLines = 1)
        }
    }
    val pictures = remember(plan, density) { plan.flyers.map { RocketPicture(it.rocket.rocket, it.scale * 1.2f * density) } }
    val brush = remember { RocketBrush() }
    val stars = remember { strokePaint(color = 0xFFE9F2FF.toInt()) }
    val sky = remember(plan) {
        listOf(0.18f, 0.4f, 0.85f).mapIndexed { index, depth -> Layer(depth, min(110, (planned.w * planned.h / 6000 / (index + 1)).toInt())) }
    }
    val end by rememberUpdatedState(onEnd)
    var time by remember(plan) { mutableFloatStateOf(0f) }
    val climbed = remember(plan) { floatArrayOf(0f) }
    fun climb(at: Float) = smooth(ShowPlan.OWN_START, ShowPlan.OWN_START + 5, at) * (1 - smooth(plan.ownBoom, plan.ownBoom + 2.5f, at) * 0.92f) * calm
    LaunchedEffect(plan) {
        var last = 0L
        while (time < plan.end) withFrameNanos { now ->
            // Goes on where it was after the app was in the background.
            val passed = if (last == 0L) 0f else min(0.05f, (now - last) / 1e9f)
            last = now
            climbed[0] += passed * climb(time) * 210
            time += passed
        }
        end()
    }
    val thinning = if (plan.flyers.size > 16) 0.65f else 1f
    // Reads the time only while drawing, so no frame recomposes or lays out anything.
    Spacer(
        Modifier.fillMaxSize().drawBehind {
            val now = time
            val w = size.width / density
            val h = size.height / density
            fun x(flyer: Flyer, at: Float) = flyer.x * w / planned.w + sin(at * 0.9f + flyer.seed) * 7 * idle(flyer, at)
            fun y(flyer: Flyer, at: Float): Float {
                val below = h + flyer.rocket.rocket.height * flyer.scale + 20
                val k = ((at - flyer.start) / flyer.travel).coerceIn(0f, 1f)
                return below + (flyer.y * h / planned.h - below) * (1 - (1 - k).pow(3)) + sin(at * 1.3f + flyer.seed * 2) * 8 * idle(flyer, at)
            }
            scale(density, Offset.Zero) {
                drawIntoCanvas { canvas ->
                    val c = canvas.nativeCanvas
                    val speed = climb(now)
                    for (layer in sky) {
                        for (index in layer.x.indices) {
                            val starX = layer.x[index] * w
                            val starY = (layer.y[index] * (h + 60) + climbed[0] * layer.depth) % (h + 60) - 30
                            layer.lines[index * 4] = starX
                            layer.lines[index * 4 + 1] = starY - speed * layer.depth * 13
                            layer.lines[index * 4 + 2] = starX
                            layer.lines[index * 4 + 3] = starY + 0.01f
                        }
                        stars.alpha = (smooth(1f, 4f, now) * (0.2f + layer.depth * 0.45f) * 255).toInt()
                        stars.strokeWidth = 0.9f + layer.depth * 1.2f
                        c.drawLines(layer.lines, stars)
                    }
                    for (flyer in plan.flyers) {
                        val age = now - flyer.boom
                        if (age < 0 || age > 5) continue
                        val radius = (if (flyer.own) 0.29f else 0.21f) * min(w, h) * (0.75f + flyer.scale * 0.35f) * if (w < 600) 1.35f else 1f
                        val middle = y(flyer, flyer.boom) - flyer.rocket.rocket.height / 2 * flyer.scale
                        brush.explosion(c, flyer.rocket.explosion, flyer.rocket.rocket.color, x(flyer, flyer.boom), middle, radius, age)
                    }
                    plan.flyers.forEachIndexed { index, flyer ->
                        if (now < flyer.start || now >= flyer.boom) return@forEachIndexed
                        val (rocketX, rocketY) = x(flyer, now) to y(flyer, now)
                        val swell = 1 + smooth(flyer.boom - 0.35f, flyer.boom, now) * 0.18f
                        brush.trail(c, flyer.rocket.rocket, rocketX, rocketY, flyer.scale, now + flyer.seed, 135f, smooth(flyer.start, flyer.start + 0.6f, now), thinning)
                        brush.rocket(c, pictures[index], rocketX, rocketY, flyer.scale * swell, now + flyer.seed, cos(now * 0.9f + flyer.seed) * 0.04f)
                    }
                }
            }
            plan.flyers.forEachIndexed { index, flyer ->
                val shown = smooth(flyer.label, flyer.label + 0.9f, now) * (1 - smooth(flyer.label + 4.6f, flyer.label + 5.8f, now))
                if (shown == 0f || now >= flyer.boom) return@forEachIndexed
                name(names[index], x(flyer, now) * density, (y(flyer, now) + 26 * flyer.scale + 7 + (1 - shown) * 6) * density, shown)
            }
        },
    )
}

private fun idle(flyer: Flyer, at: Float) = smooth(0.5f, 1f, ((at - flyer.start) / flyer.travel).coerceIn(0f, 1f))

private fun androidx.compose.ui.graphics.drawscope.DrawScope.name(text: TextLayoutResult, x: Float, y: Float, alpha: Float) {
    val edge = 6.dp.toPx()
    val left = (x - text.size.width / 2).coerceAtMost(size.width - text.size.width - edge).coerceAtLeast(edge)
    drawText(text, topLeft = Offset(left, min(y, size.height - text.size.height - edge)), alpha = alpha)
}
