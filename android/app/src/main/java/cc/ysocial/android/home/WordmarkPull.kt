package cc.ysocial.android.home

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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asAndroidPath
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
import cc.ysocial.android.ui.components.PullState
import kotlin.math.PI
import kotlin.math.sin

private const val ViewportWidth = 427f
private const val ViewportHeight = 161f
private val MarkWidth = 132.dp

private class Letter(val path: Path, val bounds: Rect) {
    val native: android.graphics.Path = path.asAndroidPath()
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
                        letters += Letter(path, path.getBounds())
                    }
                    is VectorGroup -> walk(node)
                }
            }
        }
        walk(vector.root)
        letters.sortedBy { it.bounds.left }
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
