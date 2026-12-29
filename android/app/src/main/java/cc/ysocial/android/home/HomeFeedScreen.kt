package cc.ysocial.android.home

import cc.ysocial.android.navigation.LocalHomeTop
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import cc.ysocial.android.R
import cc.ysocial.android.feed.FeedPlace
import cc.ysocial.android.feed.LocalFeedPlace
import cc.ysocial.android.post.Post
import cc.ysocial.android.post.menu.LocalPostMenu
import cc.ysocial.shared.api.FeedSurface
import cc.ysocial.shared.network.ApiError
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import cc.ysocial.android.advent.LocalAdvent
import cc.ysocial.android.advent.AdventGift
import cc.ysocial.android.newyear.LocalNewYear
import cc.ysocial.android.newyear.MidnightPill
import cc.ysocial.android.newyear.RocketStep
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.delay
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Alignment
import cc.ysocial.android.navigation.LocalFloatingNavPadding
import cc.ysocial.android.navigation.LocalNewPostTarget

private const val INVITE_AFTER_MS = 1500L

/**
 * [HomeScreen] showing the [feeds] loaded from the API, with the viewer's [outgoing] posts (still
 * being sent) on top. [active] is whether nothing covers it.
 */
@Composable
fun HomeFeedScreen(
    feeds: HomeFeeds,
    trending: TrendingTopics,
    compact: Boolean,
    active: Boolean,
    /** Whether the viewer can follow people, and so has that feed. */
    following: Boolean,
    outgoing: List<Post> = emptyList(),
    onMenuClick: () -> Unit = {},
    onSearchClick: () -> Unit = {},
    composer: ComposerSlot? = null,
) {
    val pager = rememberPagerState { 2 }
    Box(Modifier.fillMaxSize()) {
    HomeScreen(
        compact = compact,
        onMenuClick = onMenuClick,
        onSearchClick = onSearchClick,
        following = following,
        pagerState = pager,
    ) { page, top ->
        val shown = active && (!following || pager.settledPage == page)
        if (page == 0) {
            CompositionLocalProvider(LocalFeedPlace provides FeedPlace(FeedSurface.Latest, shown)) {
                ControlledFeed(feeds.latest, outgoing, top, header = { TrendingStrip(trending, active = shown) }, composer = composer, shown = shown)
            }
        } else {
            FollowingFeed(feeds, shown, outgoing, top, composer)
        }
    }
    LocalNewYear.current?.let { newYear ->
        MidnightPill(newYear, active, Modifier.align(Alignment.CenterEnd).padding(end = 8.dp))
        val invite = active && newYear.inviteDue
        LaunchedEffect(invite) {
            if (!invite) return@LaunchedEffect
            delay(INVITE_AFTER_MS)
            newYear.open(RocketStep.Invite)
        }
    }
    LocalAdvent.current?.let { AdventGift(it, Modifier.align(Alignment.BottomEnd).padding(end = 12.dp, bottom = LocalFloatingNavPadding.current)) }
    }
}

/** The feed of the people the viewer follows on its own, for those who have it in their navigation. */
@Composable
fun FollowingScreen(feeds: HomeFeeds, active: Boolean, outgoing: List<Post>, composer: ComposerSlot? = null) {
    Column(Modifier.fillMaxSize()) {
        Text(
            stringResource(R.string.nav_following),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 16.dp),
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
        FollowingFeed(feeds, active, outgoing, 0.dp, composer)
    }
}

@Composable
private fun FollowingFeed(feeds: HomeFeeds, active: Boolean, outgoing: List<Post>, top: Dp, composer: ComposerSlot?) {
    CompositionLocalProvider(LocalFeedPlace provides FeedPlace(FeedSurface.Following, active)) {
        ControlledFeed(
            feeds.following,
            outgoing,
            top,
            empty = stringResource(R.string.feed_following_empty),
            onScrolled = feeds::savePosition,
            composer = composer,
            shown = active,
        )
    }
}

@Composable
internal fun ControlledFeed(
    controller: HomeFeedController,
    outgoing: List<Post>,
    top: Dp,
    header: @Composable () -> Unit = {},
    empty: String = stringResource(R.string.no_posts),
    onScrolled: (FeedItem?, Int) -> Unit = { _, _ -> },
    composer: ComposerSlot? = null,
    shown: Boolean = false,
    listState: LazyListState = rememberLazyListState(),
    between: (@Composable (position: Int) -> Unit)? = null,
) {
    val newPostTarget = LocalNewPostTarget.current
    val menu = LocalPostMenu.current
    // A follow-up is shown under its post, not once more on its own.
    val followUps = controller.items.mapNotNullTo(HashSet()) { it.post.selfReply?.id }
    FeedList(
        top = top,
        feed = outgoing.map { FeedItem(it) } + controller.items.filterNot { item ->
            item.post.id in followUps ||
                menu != null && (menu.isHidden(item.post) || item.repostedBy?.let { menu.relations.isBlocked(it.id) } == true)
        },
        header = header,
        empty = empty,
        scrollToTopKey = LocalHomeTop.current.takeIf { it > 0 },
        loading = controller.loading,
        errorMessage = controller.error?.let { feedError(it) },
        onRetry = { controller.refresh() },
        refreshing = controller.refreshing,
        onRefresh = { controller.refresh(pulled = true) },
        canLoadMore = controller.canLoadMore,
        loadingMore = controller.loadingMore,
        loadMoreError = controller.loadMoreError?.let { feedError(it) },
        onLoadMore = controller::loadMore,
        unread = { controller.unread },
        unreadMore = controller.unreadMore,
        onReveal = controller::reveal,
        onScrolled = { item, offset ->
            controller.atTop = item == null
            onScrolled(item, offset)
        },
        onSeen = { controller.onSeen(it.post.id) },
        restore = controller.restore,
        onRestored = controller::restored,
        composer = composer?.let { slot -> { val inline = slot.inline; if (inline != null) inline() else InlineComposer(slot.placeholder, slot.onOpen) } },
        onComposerHidden = if (composer != null && shown) newPostTarget else null,
        listState = listState,
        between = between,
    )
}

@Composable
private fun feedError(error: ApiError) = "${stringResource(R.string.feed_load_failed)} (${error.traceCode})"

class ComposerSlot(val placeholder: String, val onOpen: () -> Unit, val inline: (@Composable () -> Unit)? = null)
