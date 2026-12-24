package cc.ysocial.android.home

import androidx.activity.compose.PredictiveBackHandler
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import cc.ysocial.android.R
import cc.ysocial.android.ui.theme.Corners
import com.composables.icons.lucide.R as LucideR
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** The web's header menu: the same entries in the same order. Pages the app doesn't have open in the browser. */
enum class HomeMenuItem(@StringRes val label: Int, @DrawableRes val icon: Int, private val path: String?) {
    WhatsNew(R.string.menu_whats_new, LucideR.drawable.lucide_ic_megaphone, null),
    Events(R.string.menu_events, LucideR.drawable.lucide_ic_trophy, null),
    /** Only in December. */
    Advent(R.string.advent_calendar, LucideR.drawable.lucide_ic_gift, null),
    /** Around New Year's Eve, while rockets can be built. */
    Rocket(R.string.rocket_yours, LucideR.drawable.lucide_ic_rocket, null),
    Report(R.string.menu_report, LucideR.drawable.lucide_ic_flag, "/report"),
    Bug(R.string.menu_bug, LucideR.drawable.lucide_ic_bug, "/bug"),
    Privacy(R.string.menu_privacy, LucideR.drawable.lucide_ic_file_text, "/legal/privacy"),
    Terms(R.string.menu_terms, LucideR.drawable.lucide_ic_file_text, "/legal/terms"),
    Imprint(R.string.menu_imprint, LucideR.drawable.lucide_ic_file_text, "/legal/imprint"),
    Contact(R.string.menu_contact, LucideR.drawable.lucide_ic_mail, "/contact"),
    OpenSource(R.string.menu_open_source, LucideR.drawable.lucide_ic_code_xml, "https://git.ysocial.cc/"),
    ;

    /** The page to open, or null for what the app shows itself. */
    fun url(baseUrl: String): String? = path?.let { if (it.startsWith("/")) baseUrl.trimEnd('/') + it else it }
}

@Stable
class SidebarState internal constructor(private val scope: CoroutineScope) {
    internal val progress = Animatable(0f)
    internal var widthPx = 1f

    val isOpen: Boolean get() = progress.targetValue == 1f
    val isVisible: Boolean get() = progress.value > 0f

    fun open() {
        scope.launch { progress.animateTo(1f, tween(380, easing = SidebarEasing)) }
    }

    fun close() {
        scope.launch { progress.animateTo(0f, tween(320, easing = SidebarEasing)) }
    }

    fun dragBy(delta: Float) {
        val next = (progress.value + delta / widthPx).coerceIn(0f, 1f)
        scope.launch { progress.snapTo(next) }
    }

    fun settle(velocity: Float) {
        val opening = when {
            velocity > 600f -> true
            velocity < -600f -> false
            else -> progress.value > 0.5f
        }
        if (opening) open() else close()
    }
}

@Composable
fun rememberSidebarState(): SidebarState {
    val scope = rememberCoroutineScope()
    return remember { SidebarState(scope) }
}

@Composable
fun Sidebar(
    state: SidebarState,
    enabled: Boolean,
    sidebar: @Composable ColumnScope.() -> Unit,
    content: @Composable () -> Unit,
) {
    if (!enabled) {
        content()
        return
    }
    val visible by remember { derivedStateOf { state.isVisible } }
    PredictiveBackHandler(enabled = visible) { events ->
        try {
            events.collect { event -> state.progress.snapTo(1f - event.progress * 0.6f) }
            state.close()
        } catch (cancelled: CancellationException) {
            state.open()
            throw cancelled
        }
    }
    val radius = with(LocalDensity.current) { 28.dp.toPx() }
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        val width = min(maxWidth * 0.86f, 380.dp)
        state.widthPx = with(LocalDensity.current) { width.toPx() }
        val dragState = rememberDraggableState { state.dragBy(it) }
        if (visible) {
            Column(
                Modifier
                    .width(width)
                    .fillMaxHeight()
                    .graphicsLayer {
                        val p = state.progress.value
                        val scale = 0.86f + 0.14f * p
                        scaleX = scale
                        scaleY = scale
                        transformOrigin = TransformOrigin(0f, 0.5f)
                        translationX = -state.widthPx * 0.18f * (1f - p)
                        alpha = (0.35f + 0.65f * p).coerceIn(0f, 1f)
                    }
                    .draggable(dragState, Orientation.Horizontal, onDragStopped = { state.settle(it) })
                    .windowInsetsPadding(WindowInsets.systemBars),
            ) { sidebar() }
        }
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val p = state.progress.value
                    translationX = state.widthPx * p
                    shape = RoundedCornerShape(radius * p)
                    clip = p > 0f
                },
        ) {
            content()
            if (visible) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .drawWithContent { drawRect(Color.Black, alpha = 0.5f * state.progress.value) }
                        .pointerInput(state) { detectTapGestures { state.close() } }
                        .draggable(dragState, Orientation.Horizontal, onDragStopped = { state.settle(it) }),
                )
            }
        }
    }
}

@Composable
fun SidebarRow(label: String, @DrawableRes icon: Int, destructive: Boolean = false, onClick: () -> Unit) {
    val tint = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        Modifier
            .fillMaxWidth()
            .clip(Corners.xl)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(painterResource(icon), null, Modifier.size(20.dp), tint = tint)
        Text(
            label,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Medium,
            color = if (destructive) tint else MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
fun SidebarTile(label: String, @DrawableRes icon: Int, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier
            .clip(Corners.xl)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .clickable(role = Role.Button, onClickLabel = label, onClick = onClick)
            .padding(vertical = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), label, Modifier.size(21.dp), tint = MaterialTheme.colorScheme.onSurface)
    }
}

private val SidebarEasing = CubicBezierEasing(0.2f, 0.9f, 0.25f, 1f)
