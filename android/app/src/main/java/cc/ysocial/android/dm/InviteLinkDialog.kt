package cc.ysocial.android.dm

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import cc.ysocial.android.R
import cc.ysocial.android.ui.components.AlertDialog
import cc.ysocial.android.ui.components.TextButton
import cc.ysocial.shared.text.GroupInviteLinks

private const val DEFAULT_LIFETIME = 604_800
private const val UNLIMITED = 0

@Composable
fun InviteLinkDialog(thread: ThreadController, onDismiss: () -> Unit) {
    var maxUses by rememberSaveable { mutableStateOf(UNLIMITED) }
    var lifetime by rememberSaveable { mutableStateOf(DEFAULT_LIFETIME) }
    var link by rememberSaveable { mutableStateOf<String?>(null) }
    var copied by rememberSaveable { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dm_invite_link)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Choices(stringResource(R.string.dm_invite_uses), GroupInviteLinks.useLimits, maxUses, { it.toString() }) {
                    maxUses = it
                    link = null
                }
                Choices(stringResource(R.string.dm_invite_expires), GroupInviteLinks.lifetimes, lifetime, { lifetimeLabel(it) }) {
                    lifetime = it
                    link = null
                }
                link?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                thread.actionError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            val created = link
            if (created == null) {
                TextButton(
                    enabled = !thread.busy,
                    onClick = {
                        thread.createInviteLink(maxUses.takeIf { it != UNLIMITED }, lifetime.takeIf { it != UNLIMITED }) {
                            link = it
                            copied = false
                        }
                    },
                ) { Text(stringResource(R.string.dm_invite_create)) }
            } else {
                TextButton(onClick = {
                    clipboard.setText(AnnotatedString(created))
                    copied = true
                }) { Text(stringResource(if (copied) R.string.link_copied else R.string.copy_link)) }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun Choices(title: String, values: List<Int?>, selected: Int, label: @Composable (Int) -> String, onSelect: (Int) -> Unit) {
    Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        values.forEach { value ->
            val key = value ?: UNLIMITED
            FilterChip(
                selected = key == selected,
                onClick = { onSelect(key) },
                label = { Text(if (value == null) stringResource(R.string.dm_invite_unlimited) else label(value)) },
            )
        }
    }
}

@Composable
private fun lifetimeLabel(seconds: Int): String =
    if (seconds < 86_400) pluralStringResource(R.plurals.dm_invite_hours, seconds / 3_600, seconds / 3_600)
    else pluralStringResource(R.plurals.dm_invite_days, seconds / 86_400, seconds / 86_400)
