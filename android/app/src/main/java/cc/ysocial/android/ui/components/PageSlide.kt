package cc.ysocial.android.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier

class SidebarPresence {
    var open by mutableStateOf(false)
}

val LocalSidebarPresence = staticCompositionLocalOf { SidebarPresence() }

private class SlideOrigin {
    var shown = false
    var fromLeft = false
}

@Composable
fun SlidingPage(
    visible: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable AnimatedVisibilityScope.() -> Unit,
) {
    val presence = LocalSidebarPresence.current
    val origin = remember { SlideOrigin() }
    if (visible && !origin.shown) origin.fromLeft = presence.open
    origin.shown = visible
    val sign = if (origin.fromLeft) -1 else 1
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = slideInHorizontally { sign * it },
        exit = slideOutHorizontally { sign * it },
        content = content,
    )
}
