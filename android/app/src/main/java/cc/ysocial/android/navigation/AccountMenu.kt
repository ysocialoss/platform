package cc.ysocial.android.navigation

import cc.ysocial.android.ui.components.PaintedName
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import cc.ysocial.android.home.SidebarRow
import cc.ysocial.android.home.SidebarTile
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cc.ysocial.android.R
import cc.ysocial.android.presence.LocalPresence
import cc.ysocial.android.presence.StatusIndicator
import cc.ysocial.android.ui.components.UserAvatar
import cc.ysocial.android.ui.theme.Corners
import com.composables.icons.lucide.R as LucideR

@Composable
fun ColumnScope.AccountMenu(
    account: SignedInAccount?,
    close: () -> Unit,
    onProfile: () -> Unit,
    onStatus: (() -> Unit)?,
    onSavedPosts: () -> Unit,
    onAccountSettings: () -> Unit,
    onBlockedAccounts: () -> Unit,
    onMore: () -> Unit,
    onAdvent: (() -> Unit)?,
    onRocket: (() -> Unit)?,
    onContact: () -> Unit,
    onSignIn: () -> Unit,
    onSignOut: (() -> Unit)?,
) {
    Column(
        Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (account != null) {
            AccountRow(account, onClick = { close(); onProfile() }, onStatus = onStatus)
            Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SidebarTile(stringResource(R.string.saved_posts), LucideR.drawable.lucide_ic_bookmark, Modifier.weight(1f), onSavedPosts)
                SidebarTile(stringResource(R.string.account_settings), LucideR.drawable.lucide_ic_settings, Modifier.weight(1f), onAccountSettings)
            }
            SidebarRow(stringResource(R.string.blocked_accounts), LucideR.drawable.lucide_ic_ban, onClick = onBlockedAccounts)
        } else {
            SidebarRow(stringResource(R.string.sign_in), LucideR.drawable.lucide_ic_log_in) { close(); onSignIn() }
        }
        if (onRocket != null) SidebarRow(stringResource(R.string.rocket_yours), LucideR.drawable.lucide_ic_rocket, onClick = onRocket)
        if (onAdvent != null) SidebarRow(stringResource(R.string.advent_calendar), LucideR.drawable.lucide_ic_gift, onClick = onAdvent)
        SidebarRow(stringResource(R.string.menu_contact), LucideR.drawable.lucide_ic_mail, onClick = onContact)
        SidebarRow(stringResource(R.string.menu_more), LucideR.drawable.lucide_ic_circle_ellipsis, onClick = onMore)
    }
    if (onSignOut != null) {
        Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            SidebarRow(stringResource(R.string.sign_out), LucideR.drawable.lucide_ic_log_out, destructive = true) { close(); onSignOut() }
        }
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
                PaintedName(
                    name = account.displayName.ifBlank { account.handle },
                    paint = account.paint,
                    star = account.star,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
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
