package cc.ysocial.android.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import kotlinx.coroutines.delay

@Composable
fun DelayedProgress(modifier: Modifier = Modifier, delayMillis: Long = 300) {
    val alpha = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        delay(delayMillis)
        alpha.animateTo(1f, tween(200))
    }
    CircularProgressIndicator(modifier.graphicsLayer { this.alpha = alpha.value })
}
