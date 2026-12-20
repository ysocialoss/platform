package cc.ysocial.android.ui.components

import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.launch

@Composable
fun Modifier.predictiveBack(enabled: Boolean = true, onBack: () -> Unit): Modifier {
    val scope = rememberCoroutineScope()
    val progress = remember { Animatable(0f) }
    var fromLeft by remember { mutableStateOf(true) }
    val back by rememberUpdatedState(onBack)
    PredictiveBackHandler(enabled = enabled) { events ->
        try {
            events.collect { event ->
                fromLeft = event.swipeEdge == BackEventCompat.EDGE_LEFT
                progress.snapTo(event.progress)
            }
            back()
        } catch (cancelled: CancellationException) {
            scope.launch { progress.animateTo(0f) }
            throw cancelled
        }
    }
    return graphicsLayer {
        val p = progress.value
        val scale = 1f - 0.1f * p
        scaleX = scale
        scaleY = scale
        translationX = (if (fromLeft) 1f else -1f) * p * size.width * 0.05f
        shape = RoundedCornerShape(32.dp * p)
        clip = p > 0f
    }
}

@Composable
fun PredictiveBackPage(onBack: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable () -> Unit) {
    Box(modifier.fillMaxSize().predictiveBack(enabled, onBack)) { content() }
}
