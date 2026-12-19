package cc.ysocial.android.home

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

private val CurtainEasing = CubicBezierEasing(0.2f, 0.9f, 0.25f, 1f)
private val StartWidth = 220.dp
private val ContentBlur = 28.dp
private val CurtainBlur = 36.dp
private const val MIN_MILLIS = 900L
private const val MAX_MILLIS = 5_000L

@Composable
fun StartupCurtain(ready: Boolean, content: @Composable () -> Unit) {
    var shown by rememberSaveable { mutableStateOf(true) }
    val isReady by rememberUpdatedState(ready)
    val exit = remember { Animatable(if (shown) 0f else 1f) }
    LaunchedEffect(Unit) {
        if (!shown) return@LaunchedEffect
        delay(MIN_MILLIS)
        withTimeoutOrNull(MAX_MILLIS - MIN_MILLIS) { snapshotFlow { isReady }.first { it } }
        exit.animateTo(1f, tween(700, easing = CurtainEasing))
        shown = false
    }
    val density = LocalDensity.current
    val contentBlur = with(density) { ContentBlur.toPx() }
    val curtainBlur = with(density) { CurtainBlur.toPx() }
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val radius = if (shown) contentBlur * (1f - exit.value) else 0f
                    renderEffect = if (radius > 0.5f) BlurEffect(radius, radius, TileMode.Clamp) else null
                },
        ) { content() }
        if (shown) {
            Box(
                Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) awaitPointerEvent().changes.forEach { it.consume() }
                        }
                    }
                    .graphicsLayer {
                        val p = exit.value
                        alpha = 1f - p
                        val radius = curtainBlur * p
                        renderEffect = if (radius > 0.5f) BlurEffect(radius, radius, TileMode.Decal) else null
                    }
                    .background(MaterialTheme.colorScheme.background),
                contentAlignment = Alignment.Center,
            ) {
                HeaderWordmark(
                    pull = null,
                    width = StartWidth,
                    busy = exit.value == 0f,
                    modifier = Modifier.graphicsLayer {
                        val scale = 1f + 0.12f * exit.value
                        scaleX = scale
                        scaleY = scale
                    },
                )
            }
        }
    }
}
