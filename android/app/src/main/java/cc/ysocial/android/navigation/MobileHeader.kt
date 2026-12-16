package cc.ysocial.android.navigation

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cc.ysocial.android.R
import cc.ysocial.android.home.HomeLogo
import cc.ysocial.android.presence.LocalPresence
import cc.ysocial.android.presence.StatusIndicator
import cc.ysocial.android.ui.components.UserAvatar
import com.composables.icons.lucide.R as LucideR
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.HazeColorEffect
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeProgressive
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.hazeBlur

val MobileHeaderHeight = 64.dp
private val HeaderGap = 12.dp
private val ButtonSize = 44.dp
private val HeaderIconSize = 20.dp
private val StatusSize = 18.dp

val LocalTopBarPadding = compositionLocalOf { 0.dp }

@Composable
fun mobileHeaderPadding(topInset: Dp = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()): Dp = topInset + MobileHeaderHeight + HeaderGap

@Composable
fun MobileHeader(
    hazeState: HazeState,
    profile: NavProfile?,
    unreadNotifications: Int,
    onMenu: () -> Unit,
    onNotifications: () -> Unit,
    onAccount: () -> Unit,
    onLogo: () -> Unit,
    modifier: Modifier = Modifier,
    topInset: Dp = WindowInsets.statusBars.asPaddingValues().calculateTopPadding(),
) {
    val background = MaterialTheme.colorScheme.background
    val blur = remember(background) {
        HazeBlurStyle {
            blurRadius(28.dp)
            noiseFactor(0f)
            progressive(HazeProgressive.verticalGradient(startIntensity = 1f, endIntensity = 0f))
            fallbackColorEffect(HazeColorEffect.tint(background.copy(alpha = 0.85f)))
        }
    }
    val height = topInset + MobileHeaderHeight
    Box(modifier.fillMaxWidth().height(height)) {
        Box(Modifier.matchParentSize().hazeBlur(input = HazeInput.Sources(hazeState), style = blur))
        Box(
            Modifier
                .matchParentSize()
                .background(Brush.verticalGradient(listOf(background.copy(alpha = 0.6f), Color.Transparent))),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = topInset)
                .heightIn(min = MobileHeaderHeight)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            HomeLogo(home = onLogo)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                HeaderIcon(LucideR.drawable.lucide_ic_equal, stringResource(R.string.menu), onMenu)
                if (profile != null) {
                    Box {
                        HeaderIcon(LucideR.drawable.lucide_ic_bell, stringResource(R.string.notifications), onNotifications)
                        if (unreadNotifications > 0) {
                            HeaderBadge(unreadNotifications, Modifier.align(Alignment.TopEnd).offset(x = (-6).dp, y = 6.dp))
                        }
                    }
                }
                AccountButton(profile, onAccount)
            }
        }
    }
}

@Composable
private fun HeaderIcon(icon: Int, label: String, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(ButtonSize)) {
        Icon(painterResource(icon), contentDescription = label, modifier = Modifier.size(HeaderIconSize))
    }
}

@Composable
private fun HeaderBadge(count: Int, modifier: Modifier = Modifier) {
    Box(
        modifier
            .heightIn(min = 18.dp)
            .background(MaterialTheme.colorScheme.primary, CircleShape)
            .border(2.dp, MaterialTheme.colorScheme.background, CircleShape)
            .padding(horizontal = 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = if (count > 99) "99+" else count.toString(),
            color = MaterialTheme.colorScheme.onPrimary,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun AccountButton(profile: NavProfile?, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(ButtonSize)
            .clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button, onClickLabel = stringResource(R.string.account_menu), onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (profile == null) {
            Icon(painterResource(LucideR.drawable.lucide_ic_user_round), contentDescription = stringResource(R.string.account_menu), modifier = Modifier.size(HeaderIconSize))
        } else {
            Box {
                UserAvatar(
                    url = profile.avatarUrl,
                    name = profile.displayName.ifBlank { profile.handle },
                    modifier = Modifier.size(ButtonSize),
                    shape = RoundedCornerShape(30),
                    hat = true,
                )
                LocalPresence.current?.takeIf { it.viewerId != null }?.let { presence ->
                    Box(
                        Modifier
                            .align(Alignment.BottomEnd)
                            .offset(x = 2.dp, y = 2.dp)
                            .size(StatusSize)
                            .background(MaterialTheme.colorScheme.background, CircleShape)
                            .padding(2.dp),
                    ) { StatusIndicator(presence.chosen, Modifier.matchParentSize()) }
                }
            }
        }
    }
}
