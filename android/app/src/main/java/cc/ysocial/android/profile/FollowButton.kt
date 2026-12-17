package cc.ysocial.android.profile

import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.ui.res.painterResource
import com.composables.icons.lucide.R as LucideR
import cc.ysocial.android.ui.components.Button
import androidx.compose.material3.MaterialTheme
import cc.ysocial.android.ui.components.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import cc.ysocial.android.R
import cc.ysocial.shared.api.ProfilesApi
import cc.ysocial.shared.contract.FollowState

/**
 * "Follow" (or "Follow back" when they follow the viewer), filled; "Following" (or "Friends"), outlined, once the
 * viewer follows them. Tapping either toggles. [compact] is the smaller size for list rows.
 */
@Composable
fun FollowButton(
    following: Boolean,
    followsYou: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    compact: Boolean = false,
) {
    val height = if (compact) 32.dp else 36.dp
    val padding = PaddingValues(horizontal = if (compact) 12.dp else 16.dp)
    val style = if (compact) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge
    val haptics = LocalHapticFeedback.current
    val toggle = {
        haptics.performHapticFeedback(if (following) HapticFeedbackType.ToggleOff else HapticFeedbackType.ToggleOn)
        onClick()
    }
    if (following) {
        OutlinedButton(onClick = toggle, enabled = enabled, contentPadding = padding, modifier = modifier.height(height)) {
            ButtonIcon(if (followsYou) LucideR.drawable.lucide_ic_users_round else LucideR.drawable.lucide_ic_user_check, compact)
            Text(stringResource(if (followsYou) R.string.friends else R.string.connections_following), style = style)
        }
    } else {
        Button(onClick = toggle, enabled = enabled, contentPadding = padding, modifier = modifier.height(height)) {
            ButtonIcon(LucideR.drawable.lucide_ic_user_plus, compact)
            Text(stringResource(if (followsYou) R.string.follow_back else R.string.follow), style = style)
        }
    }
}

@Composable
private fun ButtonIcon(icon: Int, compact: Boolean) {
    Icon(painterResource(icon), null, Modifier.padding(end = 6.dp).size(if (compact) 14.dp else 16.dp))
}

/** Follows or unfollows [handle], as [follow] says. */
internal suspend fun ProfilesApi.setFollowing(handle: String, follow: Boolean): FollowState =
    if (follow) follow(handle) else unfollow(handle)
