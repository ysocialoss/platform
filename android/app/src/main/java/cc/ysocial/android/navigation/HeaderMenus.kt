package cc.ysocial.android.navigation

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import cc.ysocial.android.R
import cc.ysocial.android.advent.LocalAdvent
import cc.ysocial.android.home.HomeMenuItem
import cc.ysocial.android.presence.LocalPresence
import cc.ysocial.android.presence.StatusIndicator
import cc.ysocial.android.settings.AppearanceSettings
import cc.ysocial.android.settings.ThemeMode
import cc.ysocial.android.ui.components.ActionMenuItem
import cc.ysocial.android.ui.components.ActionMenuSheet
import cc.ysocial.android.ui.components.Sheet
import cc.ysocial.android.ui.components.UserAvatar
import cc.ysocial.android.ui.theme.Corners
import com.composables.icons.lucide.R as LucideR

@Composable
fun LegalMenuSheet(onSelect: (HomeMenuItem) -> Unit, onDismiss: () -> Unit) {
    ActionMenuSheet(
        title = stringResource(R.string.menu),
        items = HomeMenuItem.entries.map { item ->
            ActionMenuItem(label = stringResource(item.label), icon = item.icon) { onSelect(item) }
        },
        onDismiss = onDismiss,
    )
}

@Composable
fun AccountMenuSheet(
    account: SignedInAccount?,
    appearance: AppearanceSettings,
    onDismiss: () -> Unit,
    onProfile: () -> Unit,
    onStatus: (() -> Unit)?,
    onAdvent: () -> Unit,
    onSavedPosts: () -> Unit,
    onAccountSettings: () -> Unit,
    onBlockedAccounts: () -> Unit,
    onSignIn: () -> Unit,
    onSignOut: (() -> Unit)?,
) {
    val advent = LocalAdvent.current?.available == true
    val items = buildList {
        if (account == null) {
            add(ActionMenuItem(stringResource(R.string.sign_in), LucideR.drawable.lucide_ic_log_in, onClick = onSignIn))
            return@buildList
        }
        if (advent) add(ActionMenuItem(stringResource(R.string.advent_calendar), LucideR.drawable.lucide_ic_gift, onClick = onAdvent))
        add(ActionMenuItem(stringResource(R.string.saved_posts), LucideR.drawable.lucide_ic_bookmark, onClick = onSavedPosts))
        add(ActionMenuItem(stringResource(R.string.account_settings), LucideR.drawable.lucide_ic_settings, onClick = onAccountSettings))
        add(ActionMenuItem(stringResource(R.string.blocked_accounts), LucideR.drawable.lucide_ic_ban, onClick = onBlockedAccounts))
        if (onSignOut != null) add(ActionMenuItem(stringResource(R.string.sign_out), LucideR.drawable.lucide_ic_log_out, destructive = true, onClick = onSignOut))
    }
    ActionMenuSheet(items = items, onDismiss = onDismiss, mutedIcons = true) { close ->
        if (account != null) {
            AccountRow(account, onClick = { close(); onProfile() }, onStatus = onStatus?.let { { close(); it() } })
        }
        ThemeSwitch(appearance.themeMode, appearance::updateThemeMode, Modifier.padding(vertical = 4.dp))
    }
}

@Composable
private fun AccountRow(account: SignedInAccount, onClick: () -> Unit, onStatus: (() -> Unit)?) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier
                .weight(1f)
                .clip(Corners.lg)
                .clickable(role = Role.Button, onClick = onClick)
                .padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            UserAvatar(
                url = account.avatarUrl,
                modifier = Modifier.size(44.dp),
                hat = true,
                name = account.displayName.ifBlank { account.handle },
            )
            Column {
                Text(
                    account.displayName.ifBlank { account.handle },
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "@${account.handle}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        val presence = LocalPresence.current?.takeIf { it.viewerId != null }
        if (presence != null && onStatus != null) {
            Box(
                Modifier
                    .size(44.dp)
                    .clip(Corners.lg)
                    .clickable(role = Role.Button, onClickLabel = stringResource(R.string.status), onClick = onStatus),
                contentAlignment = Alignment.Center,
            ) { StatusIndicator(presence.chosen, Modifier.size(14.dp)) }
        }
    }
}

@Composable
fun ThemeSwitch(selected: ThemeMode, onSelect: (ThemeMode) -> Unit, modifier: Modifier = Modifier) {
    val icons = mapOf(
        ThemeMode.System to LucideR.drawable.lucide_ic_monitor,
        ThemeMode.Light to LucideR.drawable.lucide_ic_sun,
        ThemeMode.Dark to LucideR.drawable.lucide_ic_moon,
    )
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(Corners.lg)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(4.dp)
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        ThemeMode.entries.forEach { mode ->
            val active = mode == selected
            val color = if (active) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(40.dp)
                    .then(
                        if (active) {
                            Modifier
                                .shadow(1.dp, Corners.md)
                                .background(MaterialTheme.colorScheme.background, Corners.md)
                                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, Corners.md)
                        } else {
                            Modifier
                        },
                    )
                    .clip(Corners.md)
                    .selectable(selected = active, role = Role.RadioButton, onClick = { onSelect(mode) }),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
            ) {
                Icon(painterResource(icons.getValue(mode)), contentDescription = null, tint = color, modifier = Modifier.size(14.dp))
                Text(stringResource(mode.label), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = color)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotificationsSheet(onDismiss: () -> Unit, content: @Composable (close: () -> Unit) -> Unit) {
    val height = min(672.dp, LocalConfiguration.current.screenHeightDp.dp * 0.8f)
    Sheet(onDismiss = onDismiss) {
        Box(Modifier.fillMaxWidth().height(height)) {
            content(onDismiss)
        }
    }
}
