package cc.ysocial.android.dm

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cc.ysocial.android.R
import cc.ysocial.android.post.EmbedSkeleton
import cc.ysocial.android.ui.components.Button
import cc.ysocial.android.ui.components.OutlinedButton
import cc.ysocial.android.ui.components.UserAvatar
import cc.ysocial.android.ui.theme.Corners
import cc.ysocial.shared.dm.GroupInvite

class InviteActions(
    val dm: DmController,
    val signedIn: Boolean,
    val signIn: () -> Unit,
    val open: (String?) -> Unit,
)

val LocalInviteActions = compositionLocalOf<InviteActions?> { null }

sealed interface InviteLookup {
    data class Found(val invite: GroupInvite) : InviteLookup
    data object Missing : InviteLookup
}

@Composable
fun InviteCard(inviteId: String, modifier: Modifier = Modifier) {
    val actions = LocalInviteActions.current ?: return
    val context = LocalContext.current
    LaunchedEffect(inviteId, actions.signedIn) { actions.dm.loadInvite(inviteId) }
    val lookup = actions.dm.invite(inviteId)
    if (lookup == null) {
        EmbedSkeleton(website = false)
        return
    }
    val invite = (lookup as? InviteLookup.Found)?.invite
    val member = invite?.conversationId != null
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        modifier
            .padding(top = 8.dp)
            .widthIn(max = 320.dp)
            .fillMaxWidth()
            .clip(Corners.xl)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, Corners.xl)
            .background(MaterialTheme.colorScheme.surface)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        val name = invite?.name
        if (invite != null && name != null) {
            Column {
                Text(name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    pluralStringResource(R.plurals.dm_invite_members, invite.memberCount, invite.memberCount),
                    style = MaterialTheme.typography.bodySmall,
                    color = muted,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy((-6).dp), verticalAlignment = Alignment.CenterVertically) {
                invite.members.forEach { person ->
                    UserAvatar(
                        person.avatarUrl,
                        Modifier.size(26.dp).border(2.dp, MaterialTheme.colorScheme.surface, CircleShape),
                        CircleShape,
                        name = person.displayName?.ifBlank { null } ?: person.handle,
                    )
                }
                val extra = invite.memberCount - invite.members.size
                if (extra > 0) {
                    Box(
                        Modifier.heightIn(min = 26.dp).widthIn(min = 26.dp).clip(CircleShape).background(MaterialTheme.colorScheme.onSurface),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("+$extra", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.surface)
                    }
                }
            }
        }
        val ended = when {
            invite == null -> R.string.dm_invite_unavailable
            member || invite.state == GroupInvite.ACTIVE -> null
            invite.state == GroupInvite.EXPIRED -> R.string.dm_invite_expired
            invite.state == GroupInvite.USED_UP -> R.string.dm_invite_used_up
            else -> R.string.dm_invite_unavailable
        }
        if (ended != null) {
            Text(stringResource(ended), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = muted)
        } else if (member) {
            OutlinedButton(onClick = { actions.open(invite.conversationId) }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.dm_invite_open))
            }
        } else {
            Button(
                enabled = !actions.dm.joining,
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    when {
                        !actions.signedIn -> actions.signIn()
                        actions.dm.ready == null -> {
                            actions.open(null)
                            Toast.makeText(context, R.string.messages_not_ready, Toast.LENGTH_LONG).show()
                        }
                        else -> actions.dm.joinInvite(
                            inviteId,
                            onJoined = actions.open,
                            onFailed = { Toast.makeText(context, it, Toast.LENGTH_LONG).show() },
                        )
                    }
                },
            ) { Text(stringResource(R.string.dm_invite_join)) }
        }
    }
}
