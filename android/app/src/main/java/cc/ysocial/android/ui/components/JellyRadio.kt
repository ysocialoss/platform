package cc.ysocial.android.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sign

private const val Swell = 0.2f
private const val Shrink = 0.05f
private const val Stiffness = 580f
private const val StaggerMillis = 22L

private class ChipMotion {
    val x = Animatable(0f)
    val sx = Animatable(1f)
    val sy = Animatable(1f)
}

@Composable
fun <T> JellyRadio(
    items: List<T>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    label: @Composable (item: T, on: Boolean) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val widths = remember(items.size) { mutableStateListOf<Int>().apply { repeat(items.size) { add(0) } } }
    val motions = remember(items.size) { List(items.size) { ChipMotion() } }
    val at = items.indexOf(selected).coerceAtLeast(0)
    val first = remember { mutableIntStateOf(-1) }
    val barge = with(density) { 6.dp.toPx() }
    LaunchedEffect(at, widths.toList()) {
        val instant = first.intValue == -1 || widths.any { it == 0 }
        first.intValue = at
        val push = widths[at] * Swell / 2f + barge
        val anchor = if (at == 0) widths[0] * Swell / 2f else push - widths[0] * Shrink / 2f
        motions.forEachIndexed { index, motion ->
            val on = index == at
            val far = abs(index - at)
            val x = sign((index - at).toFloat()) * push + anchor
            val scale = if (on) 1f + Swell else 1f - Shrink
            if (instant) {
                motion.x.snapTo(x)
                motion.sx.snapTo(scale)
                motion.sy.snapTo(scale)
            } else {
                val k = Stiffness * (1f - 0.12f * far.coerceAtMost(3))
                launch {
                    delay(far * StaggerMillis)
                    motion.x.animateTo(x, spring(dampingRatio = 0.75f, stiffness = k / 0.9f))
                }
                launch {
                    delay(far * StaggerMillis)
                    motion.sx.animateTo(scale, spring(dampingRatio = 0.45f, stiffness = k * 1.24f / 0.8f))
                }
                launch {
                    delay(far * StaggerMillis + 50)
                    motion.sy.animateTo(scale, spring(dampingRatio = 0.75f, stiffness = k * 0.86f / 0.95f))
                }
            }
        }
    }
    Row(
        modifier.selectableGroup().padding(horizontal = 14.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items.forEachIndexed { index, item ->
            val on = index == at
            val motion = motions[index]
            val source = remember { MutableInteractionSource() }
            val pressed by source.collectIsPressedAsState()
            val background by animateColorAsState(if (on) colors.onSurface else colors.surfaceVariant, tween(200), label = "jellyChip")
            val content by animateColorAsState(if (on) colors.surface else colors.onSurfaceVariant, tween(200), label = "jellyText")
            Box(
                Modifier
                    .onSizeChanged { if (widths[index] != it.width) widths[index] = it.width }
                    .graphicsLayer {
                        translationX = motion.x.value
                        val press = if (pressed && !on) 0.97f else 1f
                        scaleX = motion.sx.value * press
                        scaleY = motion.sy.value * press
                    }
                    .clip(CircleShape)
                    .background(background)
                    .selectable(on, interactionSource = source, indication = null, role = Role.RadioButton) {
                        if (!on) {
                            haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                            onSelect(item)
                        }
                    }
                    .height(28.dp)
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                androidx.compose.runtime.CompositionLocalProvider(
                    androidx.compose.material3.LocalContentColor provides content,
                    androidx.compose.material3.LocalTextStyle provides MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium, color = content),
                ) { label(item, on) }
            }
        }
    }
}

@Composable
fun JellyCount(count: Int, on: Boolean) {
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier
            .padding(start = 4.dp)
            .height(16.dp)
            .clip(CircleShape)
            .background(if (on) colors.surface.copy(alpha = 0.25f) else colors.primary)
            .padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            if (count > 99) "99+" else "$count",
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (on) colors.surface else colors.onPrimary,
        )
    }
}
