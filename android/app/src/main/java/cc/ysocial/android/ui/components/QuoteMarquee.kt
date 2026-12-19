package cc.ysocial.android.ui.components

import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlin.math.max
import kotlinx.coroutines.delay

private val Edge = 28.dp
private val EdgeBlur = 3.dp

@Composable
fun QuoteMarquee(text: String, style: TextStyle, color: Color, modifier: Modifier = Modifier) {
    val density = LocalDensity.current
    var boxWidth by remember { mutableIntStateOf(0) }
    var textWidth by remember { mutableIntStateOf(0) }
    val overflow = (textWidth - boxWidth).coerceAtLeast(0)
    val shift = remember(text) { Animatable(0f) }
    var moving by remember(text) { mutableStateOf(false) }
    LaunchedEffect(text, overflow) {
        shift.snapTo(0f)
        moving = false
        if (overflow <= 0) return@LaunchedEffect
        val overflowDp = with(density) { overflow.toDp().value }
        val cycle = (max(6f, overflowDp / 14f + 4f) * 1000).toLong()
        val hold = (cycle * 0.18f).toLong()
        val travel = (cycle * 0.64f).toInt()
        var target = 1f
        while (true) {
            delay(hold)
            moving = true
            shift.animateTo(target, tween(travel, easing = FastOutSlowInEasing))
            moving = false
            delay(hold)
            target = 1f - target
        }
    }
    val edges by animateFloatAsState(if (moving) 1f else 0f, tween(260), label = "quoteEdges")
    val edgePx = with(density) { Edge.toPx() }
    val blurPx = with(density) { EdgeBlur.toPx() }
    val offset = { -shift.value * overflow }

    Box(modifier.onSizeChanged { boxWidth = it.width }, contentAlignment = Alignment.CenterStart) {
        Line(
            text, style, color, offset,
            onMeasured = { textWidth = it },
            modifier = Modifier
                .fillMaxWidth()
                .clipToBounds()
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    val e = edges
                    if (e > 0f && size.width > edgePx * 2) {
                        val fade = 1f - e
                        val left = edgePx / size.width
                        drawRect(
                            Brush.horizontalGradient(
                                0f to Color.Black.copy(alpha = fade),
                                left to Color.Black,
                                1f - left to Color.Black,
                                1f to Color.Black.copy(alpha = fade),
                            ),
                            blendMode = BlendMode.DstIn,
                        )
                    }
                },
        )
        if (edges > 0f) {
            Line(
                text, style, color, offset,
                onMeasured = {},
                modifier = Modifier
                    .fillMaxWidth()
                    .clipToBounds()
                    .graphicsLayer {
                        compositingStrategy = CompositingStrategy.Offscreen
                        renderEffect = BlurEffect(blurPx, blurPx, TileMode.Decal)
                        alpha = edges
                    }
                    .drawWithContent {
                        drawContent()
                        if (size.width > edgePx * 2) {
                            val left = edgePx / size.width
                            val inner = left * 0.5f
                            drawRect(
                                Brush.horizontalGradient(
                                    0f to Color.Transparent,
                                    inner to Color.Black,
                                    left to Color.Transparent,
                                    1f - left to Color.Transparent,
                                    1f - inner to Color.Black,
                                    1f to Color.Transparent,
                                ),
                                blendMode = BlendMode.DstIn,
                            )
                        }
                    },
            )
        }
    }
}

@Composable
private fun Line(
    text: String,
    style: TextStyle,
    color: Color,
    offset: () -> Float,
    onMeasured: (Int) -> Unit,
    modifier: Modifier,
) {
    Box(modifier) {
        Text(
            text,
            style = style,
            color = color,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Clip,
            modifier = Modifier
                .wrapContentWidth(Alignment.Start, unbounded = true)
                .onSizeChanged { onMeasured(it.width) }
                .graphicsLayer { translationX = offset() },
        )
    }
}
