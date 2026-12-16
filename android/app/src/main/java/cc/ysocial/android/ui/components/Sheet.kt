package cc.ysocial.android.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cc.ysocial.android.navigation.LocalFloatingNavPadding
import cc.ysocial.android.navigation.LocalTopBarPadding
import cc.ysocial.android.ui.theme.Corners
import cc.ysocial.android.ui.theme.Radius
import cc.ysocial.android.ui.theme.SourceSans
import kotlinx.coroutines.launch

private val SheetShape = RoundedCornerShape(topStart = Radius.xl, topEnd = Radius.xl)
private val Scrim = Color.Black.copy(alpha = 0.4f)

val SheetTitleStyle = TextStyle(fontFamily = SourceSans, fontWeight = FontWeight.Medium, fontSize = 18.sp, lineHeight = 24.sp)

@Composable
fun SheetHandle() {
    Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.size(96.dp, 4.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Sheet(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    title: String? = null,
    state: SheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    content: @Composable ColumnScope.() -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        modifier = modifier,
        sheetState = state,
        shape = SheetShape,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 0.dp,
        scrimColor = Scrim,
        dragHandle = { SheetHandle() },
        contentWindowInsets = { WindowInsets(0) },
    ) {
        CompositionLocalProvider(LocalFloatingNavPadding provides 0.dp, LocalTopBarPadding provides 0.dp) {
            if (title != null) {
                Text(
                    text = title,
                    style = SheetTitleStyle,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp),
                )
            }
            content()
        }
    }
}

@Composable
fun SheetHeader(title: String, modifier: Modifier = Modifier, actions: @Composable RowScope.() -> Unit = {}) {
    Row(
        modifier = modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = SheetTitleStyle, modifier = Modifier.weight(1f))
        actions()
    }
}

class ActionMenuItem(
    val label: String,
    @DrawableRes val icon: Int,
    val destructive: Boolean = false,
    val enabled: Boolean = true,
    val trailing: (@Composable () -> Unit)? = null,
    val onClick: () -> Unit,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ActionMenuSheet(
    items: List<ActionMenuItem>,
    onDismiss: () -> Unit,
    title: String? = null,
    mutedIcons: Boolean = false,
    header: @Composable ColumnScope.(close: () -> Unit) -> Unit = {},
) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val close = { after: () -> Unit ->
        scope.launch { state.hide() }.invokeOnCompletion {
            onDismiss()
            after()
        }
        Unit
    }
    Sheet(onDismiss = onDismiss, title = title, state = state) {
        Column(
            Modifier
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = if (title != null) 16.dp else 8.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(if (title != null) 0.dp else 4.dp),
        ) {
            header { close {} }
            items.forEach { item ->
                ActionMenuRow(item, muted = mutedIcons) { close(item.onClick) }
            }
        }
    }
}

@Composable
fun ActionMenuRow(item: ActionMenuItem, muted: Boolean = false, onClick: () -> Unit = item.onClick) {
    val color = if (item.destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    val iconColor = when {
        item.destructive -> MaterialTheme.colorScheme.error
        muted -> MaterialTheme.colorScheme.onSurfaceVariant
        else -> MaterialTheme.colorScheme.onSurface
    }
    val alpha = if (item.enabled) 1f else 0.5f
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(Corners.lg)
            .clickable(enabled = item.enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            painter = painterResource(item.icon),
            contentDescription = null,
            tint = iconColor.copy(alpha = alpha),
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = item.label,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Medium,
            color = color.copy(alpha = alpha),
            modifier = Modifier.weight(1f),
        )
        item.trailing?.invoke()
    }
}
