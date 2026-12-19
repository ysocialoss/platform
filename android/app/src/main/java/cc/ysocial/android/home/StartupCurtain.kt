package cc.ysocial.android.home

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

private val CurtainEasing = CubicBezierEasing(0.2f, 0.9f, 0.25f, 1f)
private val StartWidth = 220.dp
private val HeaderWidth = 112.dp
private const val MIN_MILLIS = 900L
private const val MAX_MILLIS = 5_000L

@Composable
fun StartupCurtain(ready: Boolean) {
    var shown by rememberSaveable { mutableStateOf(true) }
    if (!shown) return
    val isReady by rememberUpdatedState(ready)
    val exit = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        delay(MIN_MILLIS)
        withTimeoutOrNull(MAX_MILLIS - MIN_MILLIS) { snapshotFlow { isReady }.first { it } }
        exit.animateTo(1f, tween(750, easing = CurtainEasing))
        shown = false
    }
    val density = LocalDensity.current
    val statusTop = WindowInsets.statusBars.getTop(density)
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) awaitPointerEvent().changes.forEach { it.consume() }
                }
            }
            .graphicsLayer { alpha = 1f - ((exit.value - 0.35f) / 0.65f).coerceIn(0f, 1f) }
            .background(MaterialTheme.colorScheme.background),
        contentAlignment = Alignment.Center,
    ) {
        val centerY = with(density) { maxHeight.toPx() } / 2f
        val headerY = statusTop + with(density) { HeaderHeight.toPx() } / 2f
        val endScale = HeaderWidth / StartWidth
        HeaderWordmark(
            pull = null,
            width = StartWidth,
            busy = exit.value == 0f,
            modifier = Modifier.graphicsLayer {
                val p = exit.value
                val scale = lerp(1f, endScale, p)
                scaleX = scale
                scaleY = scale
                translationY = lerp(0f, headerY - centerY, p)
            },
        )
    }
}
