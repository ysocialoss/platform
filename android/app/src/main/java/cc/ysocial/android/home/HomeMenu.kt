package cc.ysocial.android.home

import androidx.compose.material3.HorizontalDivider
import cc.ysocial.android.ui.theme.Corners
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import android.os.Build
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DrawerState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import cc.ysocial.android.R
import cc.ysocial.android.changelog.WhatsNew
import com.composables.icons.lucide.R as LucideR
import kotlinx.coroutines.launch
import cc.ysocial.android.celebrations.Wordmark

/** The web's header menu: the same entries in the same order. Pages the app doesn't have open in the browser. */
enum class HomeMenuItem(@StringRes val label: Int, @DrawableRes val icon: Int, private val path: String?) {
    WhatsNew(R.string.menu_whats_new, LucideR.drawable.lucide_ic_megaphone, null),
    Events(R.string.menu_events, LucideR.drawable.lucide_ic_trophy, "/events"),
    /** Only in December. */
    Advent(R.string.advent_calendar, LucideR.drawable.lucide_ic_gift, null),
    Report(R.string.menu_report, LucideR.drawable.lucide_ic_flag, "/report"),
    Bug(R.string.menu_bug, LucideR.drawable.lucide_ic_bug, "/bug"),
    Privacy(R.string.menu_privacy, LucideR.drawable.lucide_ic_file_text, "/legal/privacy"),
    Terms(R.string.menu_terms, LucideR.drawable.lucide_ic_file_text, "/legal/terms"),
    Imprint(R.string.menu_imprint, LucideR.drawable.lucide_ic_file_text, "/legal/imprint"),
    Contact(R.string.menu_contact, LucideR.drawable.lucide_ic_mail, "/contact"),
    OpenSource(R.string.menu_open_source, LucideR.drawable.lucide_ic_code_xml, "https://git.ysocial.cc/"),
    ;

    /** The page to open, or null for what the app shows itself. */
    fun url(baseUrl: String): String? = path?.let { if (it.startsWith("/")) baseUrl.trimEnd('/') + it else it }
}

/** The header menu, as a drawer that slides in from the left over the whole app ([content]), navigation included. */
@Composable
fun HomeMenuDrawer(
    state: DrawerState,
    onMore: () -> Unit,
    onSignOut: (() -> Unit)?,
    account: @Composable ColumnScope.(close: () -> Unit) -> Unit = {},
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    if (!enabled) {
        content()
        return
    }
    val scope = rememberCoroutineScope()
    val close: () -> Unit = { scope.launch { state.close() } }
    val density = LocalDensity.current
    val width = with(density) { DrawerWidth.toPx() }
    val blur = with(density) { DrawerBlur.toPx() }
    ModalNavigationDrawer(
        drawerState = state,
        // Only to swipe it closed: swiping to the right goes back or changes tabs.
        gesturesEnabled = state.isOpen,
        drawerContent = {
            // Swiping back closes it too.
            ModalDrawerSheet(
                drawerState = state,
                drawerContainerColor = MaterialTheme.colorScheme.surface,
                modifier = Modifier.width(DrawerWidth),
            ) {
                Column(Modifier.fillMaxHeight().padding(horizontal = 12.dp, vertical = 8.dp)) {
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                        Wordmark(
                            Modifier.padding(start = 16.dp, top = 16.dp, bottom = 16.dp),
                        )
                        account(close)
                    }
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
                    MenuDrawerItem(stringResource(R.string.menu_more), LucideR.drawable.lucide_ic_circle_ellipsis) {
                        close()
                        onMore()
                    }
                    if (onSignOut != null) {
                        MenuDrawerItem(stringResource(R.string.sign_out), LucideR.drawable.lucide_ic_log_out, destructive = true) {
                            close()
                            onSignOut()
                        }
                    }
                }
            }
        },
    ) {
        Box(
            Modifier.fillMaxSize().graphicsLayer {
                val offset = state.currentOffset
                val open = if (offset.isNaN()) 0f else (1f + offset / width).coerceIn(0f, 1f)
                renderEffect = if (open > 0f && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    BlurEffect(blur * open, blur * open, TileMode.Decal)
                } else {
                    null
                }
            },
        ) { content() }
    }
}

@Composable
fun MenuDrawerItem(label: String, @DrawableRes icon: Int, destructive: Boolean = false, onClick: () -> Unit) {
    val color = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
    NavigationDrawerItem(
        label = { Text(label) },
        icon = { Icon(painterResource(icon), null, Modifier.size(20.dp)) },
        selected = false,
        onClick = onClick,
        shape = Corners.xl,
        colors = NavigationDrawerItemDefaults.colors(
            unselectedContainerColor = Color.Transparent,
            unselectedIconColor = color,
            unselectedTextColor = if (destructive) color else MaterialTheme.colorScheme.onSurface,
        ),
    )
}

private val DrawerWidth = 288.dp
private val DrawerBlur = 12.dp
