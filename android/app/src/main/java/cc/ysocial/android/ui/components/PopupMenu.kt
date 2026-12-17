package cc.ysocial.android.ui.components

import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties

private val MenuShape = RoundedCornerShape(12.dp)
private val ItemShape = RoundedCornerShape(8.dp)

@Composable
fun PopupMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    items: List<ActionMenuItem>,
    header: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val state = remember { MutableTransitionState(false) }
    state.targetState = expanded
    if (!state.currentState && !state.targetState && state.isIdle) return
    val transition = rememberTransition(state, label = "popupMenu")
    val progress by transition.animateFloat({ tween(if (targetState) 140 else 100) }, label = "progress") { if (it) 1f else 0f }
    val gap = with(LocalDensity.current) { 6.dp.roundToPx() }
    val position = remember(gap) { AnchoredBelow(gap) }
    Popup(popupPositionProvider = position, onDismissRequest = onDismiss, properties = PopupProperties(focusable = true)) {
        val colors = MaterialTheme.colorScheme
        Column(
            Modifier
                .padding(8.dp)
                .graphicsLayer {
                    alpha = progress
                    val scale = 0.95f + 0.05f * progress
                    scaleX = scale
                    scaleY = scale
                    transformOrigin = TransformOrigin(0f, 0f)
                }
                .shadow(12.dp, MenuShape, clip = false)
                .clip(MenuShape)
                .background(colors.surface)
                .border(1.dp, colors.outlineVariant, MenuShape)
                .width(IntrinsicSize.Max)
                .widthIn(min = 184.dp)
                .padding(4.dp),
        ) {
            if (header != null) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp)) { header() }
            }
            items.forEach { item -> PopupMenuRow(item, onDismiss) }
        }
    }
}

@Composable
private fun PopupMenuRow(item: ActionMenuItem, onDismiss: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val tint = when {
        !item.enabled -> colors.onSurfaceVariant.copy(alpha = 0.5f)
        item.destructive -> colors.error
        else -> colors.onSurface
    }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(ItemShape)
            .clickable(enabled = item.enabled, role = Role.Button) {
                onDismiss()
                item.onClick()
            }
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            painterResource(item.icon),
            null,
            Modifier.size(16.dp),
            tint = if (item.destructive || !item.enabled) tint else colors.onSurfaceVariant,
        )
        Text(
            item.label,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = tint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        item.trailing?.invoke()
    }
}

private class AnchoredBelow(private val gap: Int) : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        val x = anchorBounds.left.coerceAtMost(windowSize.width - popupContentSize.width).coerceAtLeast(0)
        val below = anchorBounds.bottom + gap
        val y = if (below + popupContentSize.height <= windowSize.height) below else (anchorBounds.top - gap - popupContentSize.height).coerceAtLeast(0)
        return IntOffset(x, y)
    }
}
