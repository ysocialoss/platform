package cc.ysocial.android.ui.components

import kotlinx.coroutines.flow.drop
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.runtime.mutableStateOf
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import cc.ysocial.android.R
import com.composables.icons.lucide.R as LucideR
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

val RefreshDistance = 64.dp
private val MaxPull = 96.dp
private const val MinRefreshMillis = 650L
private val SettleSpring = spring<Float>(dampingRatio = 0.62f, stiffness = 260f)

@Stable
class PullState internal constructor(
    private val scope: CoroutineScope,
    internal val refreshPx: Float,
    private val maxPx: Float,
) {
    internal val distance = Animatable(0f)
    internal var refreshing by mutableStateOf(false)
    internal var startedAt by mutableLongStateOf(0L)
    internal var onRefresh: () -> Unit = {}

    val pulled: Float get() = distance.value
    val progress: Float get() = (distance.value / refreshPx).coerceIn(0f, 1.5f)
    val ready: Boolean get() = !refreshing && distance.value >= refreshPx
    val isRefreshing: Boolean get() = refreshing

    internal val connection = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            if (refreshing || available.y >= 0f || distance.value <= 0f) return Offset.Zero
            val next = (distance.value + available.y).coerceAtLeast(0f)
            val used = next - distance.value
            scope.launch { distance.snapTo(next) }
            return Offset(0f, used)
        }

        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            if (refreshing || source != NestedScrollSource.UserInput || available.y <= 0f) return Offset.Zero
            val next = (distance.value + available.y * 0.5f).coerceAtMost(maxPx)
            scope.launch { distance.snapTo(next) }
            return Offset(0f, available.y)
        }

        override suspend fun onPreFling(available: Velocity): Velocity {
            if (refreshing || distance.value <= 0f) return Velocity.Zero
            if (distance.value >= refreshPx) {
                start()
            } else {
                distance.animateTo(0f, tween(200))
            }
            return available
        }
    }

    internal fun start() {
        refreshing = true
        startedAt = System.currentTimeMillis()
        scope.launch { distance.animateTo(refreshPx, SettleSpring) }
        onRefresh()
    }

    internal suspend fun finish() {
        val left = MinRefreshMillis - (System.currentTimeMillis() - startedAt)
        if (left > 0) delay(left)
        refreshing = false
        distance.animateTo(0f, tween(420, easing = FastOutSlowInEasing))
    }
}

@Composable
fun rememberPullState(): PullState {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    return remember(density) { PullState(scope, with(density) { RefreshDistance.toPx() }, with(density) { MaxPull.toPx() }) }
}

@Composable
fun PullToRefresh(
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    state: PullState = rememberPullState(),
    indicatorTop: Dp = 0.dp,
    indicator: @Composable BoxScope.(PullState) -> Unit = { PullIndicator(it) },
    translateContent: Boolean = true,
    content: @Composable () -> Unit,
) {
    val refresh by rememberUpdatedState(onRefresh)
    state.onRefresh = { refresh() }
    LaunchedEffect(isRefreshing) {
        if (isRefreshing && !state.refreshing) {
            state.refreshing = true
            state.startedAt = System.currentTimeMillis()
            state.distance.animateTo(state.refreshPx, SettleSpring)
        } else if (!isRefreshing && state.refreshing) {
            state.finish()
        }
    }
    val haptics = LocalHapticFeedback.current
    LaunchedEffect(state) {
        snapshotFlow { state.ready }.drop(1).collect { if (it) haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate) }
    }
    val density = LocalDensity.current
    Box(modifier.nestedScroll(state.connection).clipToBounds()) {
        Box(Modifier.graphicsLayer { if (translateContent) translationY = state.pulled }) { content() }
        Box(
            Modifier
                .fillMaxWidth()
                .offset(y = indicatorTop)
                .height(with(density) { state.pulled.toDp() })
                .clipToBounds(),
            contentAlignment = Alignment.Center,
        ) { indicator(state) }
    }
}

@Composable
fun PullIndicator(state: PullState, refreshingLabel: String = stringResource(R.string.refreshing)) {
    if (state.pulled <= 0f) return
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val flip by animateFloatAsState(if (state.ready) 180f else 0f, tween(150), label = "pullArrow")
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (state.isRefreshing) {
            val spin by rememberInfiniteTransition(label = "pullSpin").animateFloat(
                0f,
                360f,
                infiniteRepeatable(tween(800, easing = LinearEasing), RepeatMode.Restart),
                label = "pullSpinAngle",
            )
            Icon(painterResource(LucideR.drawable.lucide_ic_loader_circle), null, Modifier.size(16.dp).graphicsLayer { rotationZ = spin }, tint = muted)
        } else {
            Icon(painterResource(LucideR.drawable.lucide_ic_arrow_down), null, Modifier.size(16.dp).graphicsLayer { rotationZ = flip }, tint = muted)
        }
        Text(
            when {
                state.isRefreshing -> refreshingLabel
                state.ready -> stringResource(R.string.release_to_refresh)
                else -> stringResource(R.string.pull_to_refresh)
            },
            style = MaterialTheme.typography.labelMedium,
            color = muted,
        )
    }
}

private const val StretchFactor = 0.55f
private const val StretchRanks = 6

fun pullOffset(state: PullState?, rank: Int): Float =
    (state?.pulled ?: 0f) * StretchFactor * rank.coerceIn(0, StretchRanks) / StretchRanks
