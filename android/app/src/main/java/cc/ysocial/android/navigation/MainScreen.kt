package cc.ysocial.android.navigation

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.tooling.preview.Preview
import com.composables.icons.lucide.R as LucideR
import cc.ysocial.android.home.HomeMenuItem
import cc.ysocial.android.home.HomeScreen
import cc.ysocial.android.profile.ProfileScreen
import cc.ysocial.android.settings.AppearanceSettings
import cc.ysocial.android.settings.SettingsOverlay
import cc.ysocial.android.ui.components.PlaceholderScreen
import cc.ysocial.android.ui.theme.YsocialTheme
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.ui.semantics.selected
import cc.ysocial.android.settings.SettingsSection
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

@Composable
fun MainScreen(
    modifier: Modifier = Modifier,
    appearance: AppearanceSettings = rememberPreviewAppearance(),
    onNewPostClick: () -> Unit = {},
    // Each new one moves to its tab, e.g. Home after posting.
    showTab: ShowTab? = null,
    // The shortcuts in the bar, and those that aren't. Hidden ones open from a button at its end, if there is one.
    tabs: List<BottomNavTab> = BottomNavTab.Default,
    hiddenTabs: List<BottomNavTab> = emptyList(),
    showHidden: Boolean = false,
    onProfileTabHold: () -> Unit = {},
    // What has to be seen about the account, across the top.
    banners: List<TopBanner> = emptyList(),
    // Placeholder for previews; matches the sample profile.
    account: SignedInAccount? = SignedInAccount(displayName = "whz", handle = "whz"),
    onSignOut: (() -> Unit)? = null,
    onMenuItem: (HomeMenuItem) -> Unit = {},
    onSignIn: () -> Unit = {},
    onStatusClick: (() -> Unit)? = null,
    onAdvent: () -> Unit = {},
    onSavedPosts: () -> Unit = {},
    onBlockedAccounts: () -> Unit = {},
    notificationsContent: @Composable (close: () -> Unit) -> Unit = {},
    homeContent: @Composable (active: Boolean) -> Unit = { HomeScreen() },
    // The tabs that aren't in the bar unless the viewer wants them.
    followingContent: @Composable (active: Boolean) -> Unit = {},
    searchContent: @Composable () -> Unit = {},
    savedContent: @Composable (active: Boolean) -> Unit = {},
    // The Messages tab. Previews show a placeholder.
    messagesContent: @Composable () -> Unit = { PlaceholderScreen(title = "Messages") },
    // The Activity tab, given whether it's the one being looked at. Previews show a placeholder.
    activityContent: @Composable (active: Boolean) -> Unit = { PlaceholderScreen(title = "Activity") },
    // Called when the viewer goes from the Activity tab to another one.
    onActivityLeft: () -> Unit = {},
    // Unread messages and notifications, shown on their tabs.
    unreadMessages: Int = 0,
    unreadActivity: Int = 0,
    // Settings about the account, by section. Previews show none.
    settingsContent: @Composable ColumnScope.(SettingsSection) -> Unit = {},
    // The Profile tab: the account's profile, or sign-in when signed out. Previews show the sample.
    profileContent: @Composable (onSettingsClick: () -> Unit) -> Unit = { onSettingsClick ->
        ProfileScreen(onSettingsClick = onSettingsClick)
    },
) {
    // A hidden tab that was opened comes after the others, where the button for them is.
    var opened by rememberSaveable { mutableStateOf<BottomNavTab?>(null) }
    val extra = opened?.takeIf { it in hiddenTabs }
    val pages = remember(tabs, extra) { tabs + listOfNotNull(extra) }.ifEmpty { listOf(BottomNavTab.Home) }
    val start = remember { maxOf(0, tabs.indexOf(BottomNavTab.Home)) }
    val pagerState = rememberPagerState(initialPage = start, pageCount = { pages.size })
    var hiddenOpen by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    var legalOpen by rememberSaveable { mutableStateOf(false) }
    var accountOpen by rememberSaveable { mutableStateOf(false) }
    var notificationsOpen by rememberSaveable { mutableStateOf(false) }
    val newPostShown = remember { mutableStateMapOf<BottomNavTab, Boolean>() }
    val navScroll = rememberFloatingNavScrollState()
    // The screens are the haze source; the nav's glass and the bottom blur sample them.
    val hazeState = rememberHazeState()
    LaunchedEffect(pagerState.currentPage) { navScroll.reset() }
    val onActivityTab = pages.getOrNull(pagerState.settledPage) == BottomNavTab.Activity
    val activityLeft by rememberUpdatedState(onActivityLeft)
    DisposableEffect(onActivityTab) {
        onDispose { if (onActivityTab) activityLeft() }
    }
    val latestPages by rememberUpdatedState(pages)
    suspend fun goTo(tab: BottomNavTab) {
        if (tab !in tabs && opened != tab) {
            opened = tab
            // Once it has its page.
            withTimeoutOrNull(500) { snapshotFlow { latestPages }.first { tab in it } }
        }
        val page = latestPages.indexOf(tab)
        if (page >= 0) pagerState.animateScrollToPage(page)
    }
    LaunchedEffect(showTab) {
        if (showTab != null) {
            settingsOpen = false
            accountOpen = false
            notificationsOpen = false
            goTo(showTab.tab)
        }
    }

    Surface(modifier = modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        val sheetOpen = legalOpen || accountOpen || notificationsOpen
        Box(modifier = Modifier.fillMaxSize().then(if (sheetOpen) Modifier.blur(12.dp) else Modifier)) {
            // Content runs to the bottom of the screen behind the floating bar; scrolling screens add
            // LocalFloatingNavPadding at their end so nothing stays hidden under it.
            Column(modifier = Modifier.fillMaxSize()) {
                TopBanners(banners)
                val topInset = if (banners.isNotEmpty()) 0.dp else WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
                val topBar = mobileHeaderPadding(topInset)
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    CompositionLocalProvider(LocalFloatingNavPadding provides floatingNavPadding(), LocalTopBarPadding provides topBar) {
                        // Swipe between the bar's screens. The profile's own tab pager is nested inside;
                        // swiping past its first tab hands the gesture back to this pager.
                        HorizontalPager(
                            state = pagerState,
                            modifier = Modifier
                                .fillMaxSize()
                                .hazeSource(hazeState)
                                // The blur samples this layer, so it draws its own opaque background
                                // (after hazeSource, so the background is part of what's captured).
                                .background(MaterialTheme.colorScheme.background)
                                .nestedScroll(navScroll.connection)
                                .consumeWindowInsets(WindowInsets.statusBars),
                            // Keep the screens next to the current one built, so swiping onto the profile doesn't
                            // have to compose it during the gesture.
                            beyondViewportPageCount = 1,
                            key = { pages.getOrElse(it) { _ -> it } },
                        ) { page ->
                            val tab = pages.getOrNull(page)
                            val reportNewPost = remember(tab) { { show: Boolean -> if (tab != null) newPostShown[tab] = show } }
                            val underHeader = tab == BottomNavTab.Home || tab == BottomNavTab.Following
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .then(if (underHeader) Modifier else Modifier.padding(top = topInset + MobileHeaderHeight)),
                                contentAlignment = Alignment.Center,
                            ) {
                                CompositionLocalProvider(LocalNewPostTarget provides reportNewPost) {
                                when (tab) {
                                    BottomNavTab.Home -> homeContent(pagerState.settledPage == page && !settingsOpen)
                                    BottomNavTab.Following -> followingContent(pagerState.settledPage == page && !settingsOpen)
                                    BottomNavTab.Search -> searchContent()
                                    BottomNavTab.Saved -> savedContent(pagerState.settledPage == page && !settingsOpen)
                                    BottomNavTab.Messages -> messagesContent()
                                    BottomNavTab.Activity -> activityContent(pagerState.settledPage == page && !settingsOpen)
                                    BottomNavTab.Profile -> profileContent { settingsOpen = true }
                                    null -> Unit
                                }
                                }
                            }
                        }
                    }
                    MobileHeader(
                        hazeState = hazeState,
                        profile = account?.let { NavProfile(displayName = it.displayName, handle = it.handle, avatarUrl = it.avatarUrl) },
                        unreadNotifications = unreadActivity,
                        onMenu = { legalOpen = true },
                        onNotifications = { notificationsOpen = true },
                        onAccount = { accountOpen = true },
                        onLogo = { scope.launch { goTo(BottomNavTab.Home) } },
                        topInset = topInset,
                        modifier = Modifier.align(Alignment.TopCenter),
                    )
                }
            }
            FloatingNavScrim(
                hazeState = hazeState,
                compact = navScroll.compact,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
            val badges = { tab: BottomNavTab ->
                when (tab) {
                    BottomNavTab.Messages -> unreadMessages
                    BottomNavTab.Activity -> unreadActivity
                    else -> 0
                }
            }
            // The way to the settings is on the profile, so there's always one to that.
            val hiddenButton = hiddenTabs.isNotEmpty() && (showHidden || extra != null || BottomNavTab.Profile in hiddenTabs)
            FloatingNavigation(
                tabs = tabs,
                selected = pagerState.currentPage,
                position = { pagerState.currentPage + pagerState.currentPageOffsetFraction },
                onSelect = { scope.launch { pagerState.animateScrollToPage(it) } },
                onProfileHold = onProfileTabHold,
                compact = navScroll.compact,
                onNewPostClick = onNewPostClick,
                newPostVisible = pages.getOrNull(pagerState.currentPage)?.let { newPostShown[it] } == true,
                hazeState = hazeState,
                modifier = Modifier.align(Alignment.BottomCenter),
                badges = badges,
                onHiddenClick = if (hiddenButton) ({ hiddenOpen = true }) else null,
                hiddenUnread = hiddenTabs.sumOf(badges),
                // Signed out, the tab keeps its plain icon.
                profile = account?.let { NavProfile(displayName = it.displayName, handle = it.handle, avatarUrl = it.avatarUrl) },
            )
            if (hiddenOpen) {
                HiddenTabsSheet(
                    tabs = hiddenTabs,
                    open = extra?.takeIf { pagerState.currentPage == tabs.size },
                    badges = badges,
                    onSelect = { scope.launch { goTo(it) } },
                    onDismiss = { hiddenOpen = false },
                )
            }
            if (legalOpen) LegalMenuSheet(onSelect = onMenuItem, onDismiss = { legalOpen = false })
            if (notificationsOpen) NotificationsSheet(onDismiss = { notificationsOpen = false }) { close -> notificationsContent(close) }
            if (accountOpen) {
                AccountMenuSheet(
                    account = account,
                    appearance = appearance,
                    onDismiss = { accountOpen = false },
                    onProfile = { scope.launch { goTo(BottomNavTab.Profile) } },
                    onStatus = onStatusClick,
                    onAdvent = onAdvent,
                    onSavedPosts = onSavedPosts,
                    onAccountSettings = { settingsOpen = true },
                    onBlockedAccounts = onBlockedAccounts,
                    onSignIn = onSignIn,
                    onSignOut = onSignOut,
                )
            }
            // Settings covers the whole app, nav bar included.
            SettingsOverlay(
                visible = settingsOpen,
                onClose = { settingsOpen = false },
                appearance = appearance,
                onSignOut = onSignOut?.let { signOut -> { settingsOpen = false; signOut() } },
                sectionContent = settingsContent,
            )
        }
    }
}

/** A request to go to [tab]; a new one each time. */
class ShowTab(val tab: BottomNavTab)

/** Who is signed in, as far as the main screen shows it. */
data class SignedInAccount(val displayName: String, val handle: String, val pronouns: String = "", val avatarUrl: String? = null)

/** For previews, which have no activity to create the real settings. */
@Composable
private fun rememberPreviewAppearance(): AppearanceSettings = remember { AppearanceSettings.inMemory() }

@Preview(showBackground = true)
@Composable
fun MainScreenPreview() {
    YsocialTheme {
        MainScreen()
    }
}

@Preview(name = "With a banner", showBackground = true)
@Composable
fun MainScreenBannerPreview() {
    YsocialTheme {
        MainScreen(banners = listOf(TopBanner(LucideR.drawable.lucide_ic_clock, "Awaiting approval", "You can look around already.")))
    }
}

@Preview(name = "Signed out", showBackground = true)
@Composable
fun MainScreenSignedOutPreview() {
    YsocialTheme {
        MainScreen(account = null)
    }
}
