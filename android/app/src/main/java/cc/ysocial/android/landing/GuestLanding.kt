package cc.ysocial.android.landing

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cc.ysocial.android.BuildConfig
import cc.ysocial.android.R
import cc.ysocial.android.feed.FeedPlace
import cc.ysocial.android.feed.LocalFeedPlace
import cc.ysocial.android.home.ControlledFeed
import cc.ysocial.android.home.HomeFeeds
import cc.ysocial.android.home.TrendingStrip
import cc.ysocial.android.home.TrendingTopics
import cc.ysocial.android.navigation.LocalFloatingNavPadding
import cc.ysocial.shared.api.FeedSurface
import com.composables.icons.lucide.R as LucideR
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val HeaderHeight = 72.dp
private val ScrolledHeaderHeight = 60.dp

internal fun inlineFeatureAt(position: Int, count: Int): Int? {
    if (position < 2 || (position - 2) % 3 != 0) return null
    val feature = (position - 2) / 3
    return feature.takeIf { it < count }
}

@Composable
fun GuestLanding(
    feeds: HomeFeeds,
    trending: TrendingTopics,
    active: Boolean,
    onJoin: () -> Unit,
    onLogIn: () -> Unit,
    onMenuClick: () -> Unit,
    onSearchClick: () -> Unit,
) {
    val listState = rememberLazyListState()
    val density = LocalDensity.current
    val viewport = with(density) { LocalConfiguration.current.screenHeightDp.dp.toPx() }
    val scrolledPx = with(density) { 16.dp.toPx() }
    var heroHeight by remember { mutableIntStateOf(0) }
    val scrolled by remember { derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > scrolledPx } }
    val progress by remember {
        derivedStateOf {
            if (listState.firstVisibleItemIndex > 0) 1f else (listState.firstVisibleItemScrollOffset / (viewport * 0.7f)).coerceIn(0f, 1f)
        }
    }
    val scope = rememberCoroutineScope()
    val headerPx = with(density) { (ScrolledHeaderHeight + WindowInsets.statusBars.asPaddingValues().calculateTopPadding()).roundToPx() }
    val peek: () -> Unit = { scope.launch { listState.animateScrollToItem(0, (heroHeight - headerPx).coerceAtLeast(0)) } }
    val dockSpace = 58.dp + 32.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val features = Feature.entries
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        CompositionLocalProvider(
            LocalFloatingNavPadding provides dockSpace,
            LocalFeedPlace provides FeedPlace(FeedSurface.Latest, active),
        ) {
            ControlledFeed(
                controller = feeds.latest,
                outgoing = emptyList(),
                top = 0.dp,
                header = {
                    Column {
                        Hero(
                            progress = { progress },
                            onJoin = onJoin,
                            onPeek = peek,
                            modifier = Modifier.onSizeChanged { heroHeight = it.height },
                        )
                        TrendingStrip(trending, active = active)
                    }
                },
                shown = active,
                listState = listState,
                between = { position ->
                    inlineFeatureAt(position, features.size)?.let { index ->
                        Box(Modifier.fillMaxWidth().padding(horizontal = 26.dp, vertical = 30.dp), contentAlignment = Alignment.Center) {
                            FeatureCard(features[index], tilt = if (index % 2 == 0) -2f else 2f)
                        }
                    }
                },
            )
        }
        LandingHeader(scrolled, onMenuClick, onSearchClick, onLogIn, Modifier.align(Alignment.TopCenter))
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(16.dp)
                .graphicsLayer {
                    translationY = (1f - progress) * 120.dp.toPx()
                    alpha = if (progress > 0f) 1f else 0f
                },
        ) {
            StickerButton(stringResource(R.string.landing_get_handle), onJoin, Modifier.fillMaxWidth(), large = true, rotation = 0f)
        }
    }
}

@Composable
private fun LandingHeader(scrolled: Boolean, onMenu: () -> Unit, onSearch: () -> Unit, onLogIn: () -> Unit, modifier: Modifier = Modifier) {
    val background by animateColorAsState(
        if (scrolled) MaterialTheme.colorScheme.background else MaterialTheme.colorScheme.background.copy(alpha = 0f),
        tween(300),
        label = "LandingHeader",
    )
    val height by animateDpAsState(if (scrolled) ScrolledHeaderHeight else HeaderHeight, tween(300), label = "LandingHeaderHeight")
    Row(
        modifier
            .fillMaxWidth()
            .background(background)
            .statusBarsPadding()
            .height(height)
            .padding(start = 4.dp, end = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onMenu) {
            Icon(painterResource(LucideR.drawable.lucide_ic_menu), stringResource(R.string.menu), Modifier.size(22.dp))
        }
        Image(
            painterResource(R.drawable.wordmark),
            contentDescription = stringResource(R.string.app_name),
            colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.onBackground),
            modifier = Modifier.height(30.dp),
        )
        Spacer(Modifier.weight(1f))
        IconButton(onClick = onSearch) {
            Icon(painterResource(LucideR.drawable.lucide_ic_search), stringResource(R.string.search), Modifier.size(22.dp))
        }
        StickerButton(stringResource(R.string.landing_log_in), onLogIn, compact = true, rotation = 0f)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Hero(progress: () -> Float, onJoin: () -> Unit, onPeek: () -> Unit, modifier: Modifier = Modifier) {
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    Box(modifier.fillMaxWidth().clipToBounds()) {
        Echo(Modifier.matchParentSize().graphicsLayer { translationY = -progress() * 100.dp.toPx() })
        Column(
            Modifier
                .fillMaxWidth()
                .padding(top = top + HeaderHeight + 40.dp, start = 20.dp, end = 20.dp, bottom = 64.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                Modifier.graphicsLayer {
                    val p = progress()
                    alpha = (1f - p * 1.6f).coerceIn(0f, 1f)
                    translationY = -p * 96.dp.toPx()
                },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Title()
                Subtitle(onPeek, Modifier.padding(top = 28.dp))
                FlowRow(
                    Modifier.padding(top = 34.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    StickerButton(
                        stringResource(R.string.landing_get_handle),
                        onJoin,
                        large = true,
                        trailingIcon = LucideR.drawable.lucide_ic_arrow_right,
                    )
                    PeekButton(onPeek)
                }
            }
            Box(Modifier.padding(top = 44.dp, bottom = 24.dp)) {
                Stepper(Modifier.graphicsLayer { rotationZ = -3f })
                val uri = LocalUriHandler.current
                StickerTag(
                    stringResource(R.string.landing_ai_slop),
                    LucideR.drawable.lucide_ic_ban,
                    Modifier.align(Alignment.BottomEnd).offset(x = 10.dp, y = 28.dp).graphicsLayer { rotationZ = -8f },
                    onClick = { uri.openUri("${BuildConfig.API_URL.trimEnd('/')}/legal/terms?lang=en#ai") },
                )
            }
        }
    }
}

@Composable
private fun Title() {
    val title = stringResource(R.string.landing_title)
    val style = display(76.sp, lineHeight = 0.85f, spacing = -0.05f)
    val color = MaterialTheme.colorScheme.onBackground
    val drop = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        delay(400)
        drop.animateTo(1f, spring(dampingRatio = 0.45f, stiffness = Spring.StiffnessLow))
    }
    Box {
        Text(
            "\u201C",
            style = display(128.sp, lineHeight = 1f, spacing = 0f),
            color = Sticker.Brand,
            modifier = Modifier.offset(x = (-26).dp, y = (-34).dp).graphicsLayer { rotationZ = -8f },
        )
        Row {
            Text(title.dropLast(1), style = style, color = color)
            Box {
                Text(title.takeLast(1), style = style, color = color)
                Image(
                    painterResource(R.drawable.sticker_hat),
                    contentDescription = null,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = (-4).dp, y = 22.dp)
                        .width(36.dp)
                        .graphicsLayer {
                            val t = drop.value
                            translationY = (1f - t) * -100.dp.toPx()
                            rotationZ = 18f + (1f - t) * -48f
                            alpha = t.coerceIn(0f, 1f)
                        },
                )
            }
        }
    }
}

@Composable
private fun Subtitle(onPeek: () -> Unit, modifier: Modifier = Modifier) {
    val site = BuildConfig.API_URL.trimEnd('/')
    val links = TextLinkStyles(SpanStyle(color = MaterialTheme.colorScheme.onBackground, fontWeight = FontWeight.SemiBold))
    val peek = LinkAnnotation.Clickable("peek", links) { onPeek() }
    val text = buildAnnotatedString {
        append(stringResource(R.string.landing_sub_1))
        withLink(LinkAnnotation.Url("$site/legal/feed?lang=en", links)) { append(stringResource(R.string.landing_sub_feed_rules)) }
        append(", ")
        withLink(peek) { append(stringResource(R.string.landing_sub_voice_posts)) }
        append(stringResource(R.string.landing_sub_and))
        withLink(peek) { append(stringResource(R.string.landing_sub_voice_chats)) }
        append(stringResource(R.string.landing_sub_with))
        withLink(peek) { append(stringResource(R.string.landing_sub_linked)) }
        append(stringResource(R.string.landing_sub_linked_end))
        withLink(LinkAnnotation.Url(GITHUB_URL, links)) { append(stringResource(R.string.landing_sub_community)) }
        append(stringResource(R.string.landing_sub_under))
        withLink(LinkAnnotation.Url("$site/legal/privacy?lang=en", links)) { append(stringResource(R.string.landing_sub_gdpr)) }
        append(stringResource(R.string.landing_sub_zero))
        withLink(LinkAnnotation.Url("$site/legal/terms?lang=en#ai", links)) { append(stringResource(R.string.landing_sub_slop)) }
        append(".")
    }
    Text(
        text,
        modifier = modifier,
        style = TextStyle(fontSize = 17.sp, lineHeight = 26.sp, textAlign = TextAlign.Center),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun PeekButton(onClick: () -> Unit) {
    val transition = rememberInfiniteTransition(label = "Peek")
    val nudge by transition.animateFloat(0f, 1f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "PeekNudge")
    Row(
        Modifier
            .height(58.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(R.string.landing_peek), style = display(18.sp, weight = 750, lineHeight = 1f, spacing = 0f), color = MaterialTheme.colorScheme.onBackground)
        Icon(
            painterResource(LucideR.drawable.lucide_ic_arrow_down),
            null,
            Modifier.size(20.dp).graphicsLayer { translationY = nudge * 4.dp.toPx() },
            tint = MaterialTheme.colorScheme.onBackground,
        )
    }
}

@Composable
private fun Echo(modifier: Modifier = Modifier) {
    val color = if (isDark()) Color(22, 219, 101).copy(alpha = 0.085f) else Color(13, 40, 24).copy(alpha = 0.08f)
    val lines = listOf(R.string.landing_echo_1, R.string.landing_echo_2, R.string.landing_echo_3, R.string.landing_echo_1).map { stringResource(it) }
    val measurer = rememberTextMeasurer()
    val stroke = with(LocalDensity.current) { 2.dp.toPx() }
    val style = display(80.sp, lineHeight = 0.88f, spacing = -0.04f).copy(color = color, drawStyle = Stroke(stroke))
    val layouts = remember(lines, style) {
        lines.map { line ->
            val half = "$line ".repeat(Math.ceil(64.0 / (line.length + 1)).toInt())
            measurer.measure(half + half, style, softWrap = false, maxLines = 1)
        }
    }
    val transition = rememberInfiniteTransition(label = "Echo")
    val drift by transition.animateFloat(0f, 1f, infiniteRepeatable(tween(90_000, easing = LinearEasing)), label = "EchoDrift")
    Canvas(modifier.clipToBounds()) {
        rotate(-8f) {
            val lineHeight = layouts.first().size.height.toFloat()
            var y = (size.height - lineHeight * layouts.size) / 2f
            layouts.forEachIndexed { index, layout ->
                val half = layout.size.width / 2f
                val x = if (index % 2 == 0) -drift * half else -(1f - drift) * half
                drawText(layout, topLeft = Offset(x - size.width * 0.2f, y))
                y += lineHeight
            }
        }
    }
}
