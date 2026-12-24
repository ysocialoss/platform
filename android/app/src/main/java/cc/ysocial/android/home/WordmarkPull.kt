package cc.ysocial.android.home

import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.Dp
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateListOf
import android.graphics.Paint as NativePaint
import android.graphics.PathMeasure
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.VectorGroup
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.ui.graphics.vector.toPath
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.unit.dp
import cc.ysocial.android.R
import cc.ysocial.android.celebrations.LocalCelebrations
import cc.ysocial.android.ui.components.PullState
import kotlin.math.PI
import kotlin.math.sin

private const val ViewportWidth = 427f
private const val ViewportHeight = 161f
private val MarkWidth = 132.dp

private class Letter(val path: Path, val bounds: Rect, val fill: Brush?) {
    val native: android.graphics.Path = path.asAndroidPath()

    /** The hat is the only part that isn't on the line of the letters. */
    val hat: Boolean get() = bounds.top < 20f
}

@Composable
private fun rememberLetters(): List<Letter> {
    val vector = ImageVector.vectorResource(R.drawable.wordmark)
    return remember(vector) {
        val letters = ArrayList<Letter>()
        fun walk(group: VectorGroup) {
            group.forEach { node ->
                when (node) {
                    is VectorPath -> {
                        val path = node.pathData.toPath()
                        path.fillType = node.pathFillType
                        letters += Letter(path, path.getBounds(), node.fill)
                    }
                    is VectorGroup -> walk(node)
                }
            }
        }
        walk(vector.root)
        letters.sortedBy { it.bounds.left }
    }
}

/** The hat or the confetti of a festive wordmark, moving as one. */
private class Decoration(val parts: List<VectorPath>, val hat: Boolean) {
    val paths = parts.map { it.pathData.toPath() }
    val bounds = paths.map { it.getBounds() }.reduce { all, next ->
        Rect(minOf(all.left, next.left), minOf(all.top, next.top), maxOf(all.right, next.right), maxOf(all.bottom, next.bottom))
    }
}

// How much further down the letters are in the festive drawing.
private const val FestiveOffset = 95f

@Composable
private fun rememberDecorations(): List<Decoration> {
    val vector = ImageVector.vectorResource(R.drawable.wordmark_new_year)
    return remember(vector) {
        vector.root.filterIsInstance<VectorGroup>().map { group -> Decoration(group.filterIsInstance<VectorPath>(), hat = group.name == "hat") }
    }
}

private fun DrawScope.drawDecoration(decoration: Decoration) = decoration.parts.forEachIndexed { index, part ->
    part.fill?.let { drawPath(decoration.paths[index], it, alpha = part.fillAlpha) }
    part.stroke?.let {
        drawPath(decoration.paths[index], it, alpha = part.strokeAlpha, style = Stroke(part.strokeLineWidth, cap = part.strokeLineCap, join = part.strokeLineJoin))
    }
}

@Composable
fun WordmarkPull(state: PullState) {
    val letters = rememberLetters()
    val green = Color(0xFF16DB65)
    val ink = MaterialTheme.colorScheme.onSurface
    val filled by animateFloatAsState(
        if (state.ready || state.isRefreshing) 1f else 0f,
        spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMediumLow),
        label = "wordmarkFill",
    )
    val wave by rememberInfiniteTransition(label = "wordmarkWave").animateFloat(
        0f,
        1f,
        infiniteRepeatable(tween(1100, easing = LinearEasing), RepeatMode.Restart),
        label = "wordmarkWavePhase",
    )
    val segment = remember { android.graphics.Path() }
    val stroke = remember { NativePaint(NativePaint.ANTI_ALIAS_FLAG).apply { style = NativePaint.Style.STROKE; strokeJoin = NativePaint.Join.ROUND; strokeCap = NativePaint.Cap.ROUND } }
    Canvas(Modifier.size(MarkWidth, MarkWidth * (ViewportHeight / ViewportWidth))) {
        val progress = state.progress
        val refreshing = state.isRefreshing
        val unit = size.width / ViewportWidth
        val lift = 10.dp.toPx() / unit
        val bob = 5.dp.toPx() / unit
        stroke.strokeWidth = 1.6.dp.toPx() / unit
        val count = letters.size
        scale(unit, unit, pivot = Offset.Zero) {
            letters.forEachIndexed { index, letter ->
                val start = index * 0.5f / count
                val reveal = if (refreshing) 1f else ((progress - start) / 0.5f).coerceIn(0f, 1f)
                if (reveal <= 0f) return@forEachIndexed
                val phase = (wave - index / count.toFloat() * 0.6f).let { it - kotlin.math.floor(it) }
                val swell = if (refreshing) sin(phase * 2 * PI).toFloat().coerceAtLeast(0f) else 0f
                val dy = (1f - reveal) * lift - swell * bob
                val pop = 1f + 0.06f * filled * (1f - filled).coerceAtLeast(0f) * 4f + 0.04f * swell
                translate(0f, dy) {
                    scale(pop, pop, pivot = letter.bounds.center) {
                        val fillAlpha = filled * if (refreshing) 0.55f + 0.45f * swell else 1f
                        if (fillAlpha > 0f) drawPath(letter.path, green.copy(alpha = fillAlpha.coerceIn(0f, 1f)))
                        val outline = (1f - filled).coerceIn(0f, 1f)
                        if (outline > 0f) {
                            stroke.color = (if (reveal >= 1f) green else ink).copy(alpha = reveal * outline).toArgb()
                            segment.reset()
                            val measure = PathMeasure(letter.native, false)
                            do {
                                measure.getSegment(0f, measure.length * reveal, segment, true)
                            } while (measure.nextContour())
                            drawContext.canvas.nativeCanvas.drawPath(segment, stroke)
                        }
                    }
                }
            }
        }
    }
}

class HeaderPull {
    internal val states = mutableStateListOf<PullState>()

    val active: PullState? get() = states.firstOrNull { it.isRefreshing || it.pulled > 0f }
}

val LocalHeaderPull = compositionLocalOf<HeaderPull?> { null }

@Composable
fun HeaderWordmark(pull: HeaderPull?, modifier: Modifier = Modifier, width: Dp = 112.dp, busy: Boolean = false) {
    val letters = rememberLetters()
    val decorations = if (LocalCelebrations.current?.today?.newYear?.active == true) rememberDecorations() else emptyList()
    val name = stringResource(R.string.app_name)
    val state = pull?.active
    val ready = busy || state != null && (state.ready || state.isRefreshing)
    val pop by animateFloatAsState(
        if (ready) 1f else 0f,
        spring(dampingRatio = 0.42f, stiffness = Spring.StiffnessMediumLow),
        label = "wordmarkPop",
    )
    val refreshing = busy || state?.isRefreshing == true
    val wave = if (refreshing) {
        rememberInfiniteTransition(label = "headerWave").animateFloat(
            0f,
            1f,
            infiniteRepeatable(tween(1000, easing = LinearEasing), RepeatMode.Restart),
            label = "headerWavePhase",
        )
    } else {
        null
    }
    val green = Color(0xFF16DB65)
    Canvas(
        modifier
            .size(width, width * (ViewportHeight / ViewportWidth))
            .semantics { contentDescription = name },
    ) {
        val progress = (state?.progress ?: 0f).coerceIn(0f, 1f)
        val phaseNow = wave?.value ?: 0f
        val unit = size.width / ViewportWidth
        val lift = 7.dp.toPx() / unit
        val count = letters.size
        val grow = 1f + 0.1f * progress + 0.06f * pop
        scale(grow, grow, pivot = Offset(size.width / 2f, size.height / 2f)) {
            scale(unit, unit, pivot = Offset.Zero) {
                fun moving(index: Int, bounds: Rect, draw: DrawScope.() -> Unit) {
                    val stagger = index / count.toFloat()
                    val reach = ((progress * 1.6f) - stagger * 0.6f).coerceIn(0f, 1f)
                    val eased = 1f - (1f - reach) * (1f - reach)
                    val phase = (phaseNow - stagger * 0.7f).let { it - kotlin.math.floor(it) }
                    val swell = if (refreshing) sin(phase * 2 * PI).toFloat().coerceAtLeast(0f) else 0f
                    val dy = -(eased * (1f - pop) * 0.6f + swell) * lift
                    val stretch = 1f + 0.12f * eased * (1f - pop) + 0.08f * swell
                    translate(0f, dy) {
                        scale(1f / stretch.coerceAtLeast(1f).let { kotlin.math.sqrt(it) }, stretch, pivot = Offset(bounds.center.x, bounds.bottom), block = draw)
                    }
                }
                letters.forEachIndexed { index, letter ->
                    // The party hat takes the place of the usual one, the only part that isn't a letter.
                    if (decorations.isNotEmpty() && letter.hat) return@forEachIndexed
                    moving(index, letter.bounds) { drawPath(letter.path, letter.fill ?: SolidColor(green)) }
                }
                decorations.forEach { decoration ->
                    val index = if (decoration.hat) letters.indexOfFirst { it.hat } else count
                    moving(index, decoration.bounds.translate(0f, -FestiveOffset)) {
                        translate(0f, -FestiveOffset) { drawDecoration(decoration) }
                    }
                }
            }
        }
    }
}
