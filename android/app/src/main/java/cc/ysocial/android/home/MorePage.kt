package cc.ysocial.android.home

import cc.ysocial.android.ui.components.PredictiveBackPage
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import cc.ysocial.android.BuildConfig
import cc.ysocial.android.R
import cc.ysocial.android.advent.LocalAdvent
import cc.ysocial.android.settings.SettingsPage
import cc.ysocial.android.ui.theme.Corners

@Composable
fun MoreOverlay(visible: Boolean, onSelect: (HomeMenuItem) -> Unit, onClose: () -> Unit) {
    AnimatedVisibility(visible = visible, enter = slideInHorizontally { -it }, exit = slideOutHorizontally { -it }) {
        PredictiveBackPage(onBack = onClose) {
            SettingsPage(title = stringResource(R.string.menu_more), onBack = onClose) {
                MoreContent(onSelect)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MoreContent(onSelect: (HomeMenuItem) -> Unit) {
    val advent = LocalAdvent.current?.available == true
    val featured = listOfNotNull(
        HomeMenuItem.WhatsNew,
        HomeMenuItem.Events,
        HomeMenuItem.Advent.takeIf { advent },
    )
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            featured.forEach { item ->
                Tile(item, Modifier.weight(1f)) { onSelect(item) }
            }
        }
        Group(R.string.menu_help) {
            listOf(HomeMenuItem.Report, HomeMenuItem.Bug, HomeMenuItem.Contact).forEach { item ->
                Line(item) { onSelect(item) }
            }
        }
        Group(R.string.menu_legal) {
            FlowRow(
                Modifier.padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf(HomeMenuItem.Privacy, HomeMenuItem.Terms, HomeMenuItem.Imprint, HomeMenuItem.OpenSource).forEach { item ->
                    Chip(item) { onSelect(item) }
                }
            }
        }
        Text(
            stringResource(R.string.menu_version, BuildConfig.VERSION_NAME),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth().padding(bottom = 24.dp),
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun Tile(item: HomeMenuItem, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier
            .height(96.dp)
            .clip(Corners.xl)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(14.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Icon(painterResource(item.icon), null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary)
        Text(stringResource(item.label), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 2)
    }
}

@Composable
private fun Group(label: Int, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            stringResource(label),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 4.dp),
        )
        Column(Modifier.fillMaxWidth().clip(Corners.xl).background(MaterialTheme.colorScheme.surfaceContainer)) { content() }
    }
}

@Composable
private fun Line(item: HomeMenuItem, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        MenuIcon(item.icon)
        Text(stringResource(item.label), style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun Chip(item: HomeMenuItem, onClick: () -> Unit) {
    Row(
        Modifier
            .clip(Corners.lg)
            .background(MaterialTheme.colorScheme.background)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(painterResource(item.icon), null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(stringResource(item.label), style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun MenuIcon(@DrawableRes icon: Int) {
    Icon(painterResource(icon), null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
}
