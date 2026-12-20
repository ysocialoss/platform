package cc.ysocial.android.presence

import cc.ysocial.android.ui.theme.Corners
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import cc.ysocial.android.R
import cc.ysocial.android.settings.SettingsError
import cc.ysocial.android.ui.errorMessage
import cc.ysocial.shared.api.PresenceStatus
import com.composables.icons.lucide.R as LucideR
import kotlinx.coroutines.launch

private val PresenceStatus.hint: Int
    get() = when (this) {
        PresenceStatus.Online -> R.string.status_online_hint
        PresenceStatus.Idle -> R.string.status_idle_hint
        PresenceStatus.DoNotDisturb -> R.string.status_dnd_hint
        PresenceStatus.Offline -> R.string.status_offline_hint
    }

/** Online, Idle, Do Not Disturb or Offline, and what each does. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StatusSheet(presence: PresenceController, onDismiss: () -> Unit) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet) {
        Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp).navigationBarsPadding().selectableGroup()) {
            Text(
                stringResource(R.string.status_set),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 8.dp),
            )
            PresenceStatus.entries.forEach { status ->
                val selected = status == presence.chosen
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(Corners.xl)
                        .selectable(selected, role = Role.RadioButton) {
                            presence.choose(status)
                            scope.launch { sheet.hide() }.invokeOnCompletion { onDismiss() }
                        }
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    StatusIndicator(status, Modifier.size(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(status.label), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                        Text(stringResource(status.hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (selected) Icon(painterResource(LucideR.drawable.lucide_ic_check), null, Modifier.size(18.dp))
                }
            }
            presence.error?.let { SettingsError(errorMessage(it)) }
        }
    }
}
