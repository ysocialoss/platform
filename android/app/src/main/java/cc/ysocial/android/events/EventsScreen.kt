package cc.ysocial.android.events

import android.content.Intent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cc.ysocial.android.BuildConfig
import cc.ysocial.android.R
import cc.ysocial.android.post.PostTextView
import cc.ysocial.android.ui.components.Bone
import cc.ysocial.android.ui.components.JellyRadio
import cc.ysocial.android.ui.components.Skeleton
import cc.ysocial.android.ui.components.predictiveBack
import cc.ysocial.shared.network.ApiError
import com.composables.icons.lucide.R as LucideR
import java.time.Instant

@Composable
fun EventsOverlay(visible: Boolean, api: EventsApi, onClose: () -> Unit) {
    var slug by rememberSaveable { mutableStateOf<String?>(null) }
    AnimatedVisibility(visible = visible, enter = slideInHorizontally { it }, exit = slideOutHorizontally { it }) {
        Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
            AnimatedContent(
                targetState = slug,
                transitionSpec = {
                    if (targetState != null) {
                        (slideInHorizontally(tween(280)) { it } + fadeIn()).togetherWith(slideOutHorizontally(tween(280)) { -it / 4 } + fadeOut())
                    } else {
                        (slideInHorizontally(tween(280)) { -it / 4 } + fadeIn()).togetherWith(slideOutHorizontally(tween(280)) { it } + fadeOut())
                    }
                },
                label = "events",
            ) { open ->
                if (open == null) {
                    EventsList(api, onOpen = { slug = it }, onBack = onClose)
                } else {
                    EventScreen(api, open, onBack = { slug = null })
                }
            }
        }
    }
}

@Composable
private fun TopBar(onBack: () -> Unit, title: String? = null, actions: @Composable () -> Unit = {}) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.statusBars).padding(horizontal = 4.dp, vertical = 4.dp),
    ) {
        IconButton(onClick = onBack) {
            Icon(painterResource(LucideR.drawable.lucide_ic_arrow_left), stringResource(R.string.back))
        }
        Text(
            title.orEmpty(),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f).padding(start = 4.dp),
        )
        actions()
    }
}

private val Groups = listOf(
    EventPhase.Live to R.string.events_group_live,
    EventPhase.Judging to R.string.events_group_judging,
    EventPhase.Upcoming to R.string.events_group_upcoming,
    EventPhase.Ended to R.string.events_group_ended,
)

@Composable
private fun EventsList(api: EventsApi, onOpen: (String) -> Unit, onBack: () -> Unit) {
    var attempt by remember { mutableIntStateOf(0) }
    var events by remember { mutableStateOf<List<EventSummary>?>(null) }
    var error by remember { mutableStateOf<Throwable?>(null) }
    LaunchedEffect(attempt) {
        error = null
        try {
            events = api.list().second
        } catch (failure: ApiError) {
            error = failure
        }
    }
    Column(Modifier.fillMaxSize().predictiveBack(onBack = onBack)) {
        TopBar(onBack)
        LazyColumn(
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.navigationBars),
        ) {
            item(key = "header") {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 16.dp)) {
                    Icon(painterResource(LucideR.drawable.lucide_ic_trophy), null, tint = Gold, modifier = Modifier.size(44.dp))
                    Text(stringResource(R.string.menu_events), fontSize = 52.sp, lineHeight = 56.sp, fontWeight = FontWeight.Bold)
                    Text(
                        stringResource(R.string.events_subtitle),
                        style = MaterialTheme.typography.titleMedium,
                        textAlign = TextAlign.Center,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f),
                    )
                }
            }
            val failure = error
            val list = events
            when {
                failure != null && list == null -> item(key = "error") {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                        ErrorLine(eventError(failure))
                        OutlinedButton(onClick = { attempt++ }) { Text(stringResource(R.string.try_again)) }
                    }
                }
                list == null -> items(3, key = { "skeleton-$it" }) { EventCardSkeleton() }
                list.isEmpty() -> item(key = "empty") { EmptyCard(stringResource(R.string.events_empty)) }
                else -> Groups.forEach { (phase, title) ->
                    val group = list.filter { it.phase == phase }
                    if (group.isNotEmpty()) {
                        item(key = "title-$phase") { SectionTitle(stringResource(title), Modifier.padding(top = 12.dp)) }
                        items(group, key = { it.slug }) { EventCard(api, it, onClick = { onOpen(it.slug) }) }
                    }
                }
            }
        }
    }
}

private val Gold = Color(0xFFF59E0B)

@Composable
private fun EventCard(api: EventsApi, event: EventSummary, onClick: () -> Unit) {
    val live = event.phase == EventPhase.Live
    Column(Modifier.fillMaxWidth().clip(CardShape).background(cardFill()).clickable(onClick = onClick)) {
        val cover = event.cover
        if (cover != null) {
            Box(Modifier.fillMaxWidth().aspectRatio(5f / 2f)) {
                EventPicture(api.assetUrl(event.slug, cover.id), cover, Modifier.fillMaxSize())
            }
        } else {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.fillMaxWidth().height(136.dp).background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.04f)),
            ) {
                val icon = when (event.phase) {
                    EventPhase.Live -> LucideR.drawable.lucide_ic_trophy
                    EventPhase.Upcoming -> LucideR.drawable.lucide_ic_gift
                    EventPhase.Judging -> LucideR.drawable.lucide_ic_star
                    EventPhase.Ended -> LucideR.drawable.lucide_ic_heart
                }
                Icon(painterResource(icon), null, tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f), modifier = Modifier.size(56.dp))
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(20.dp)) {
            if (live) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.events_live), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = LiveGreen)
                    event.stageTitle?.let { Text(it, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium) }
                }
            }
            Text(event.title, fontSize = 24.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold)
            if (event.tagline.isNotBlank()) {
                Text(event.tagline, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f))
            }
            val start = event.startsAt
            val end = event.endsAt
            if (start != null && end != null) {
                Text(
                    dateRange(start, end),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun EventCardSkeleton() {
    Skeleton(Modifier.fillMaxWidth().clip(CardShape).background(cardFill())) {
        Bone(height = 136.dp, shape = RoundedCornerShape(0.dp))
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Bone(180.dp, 22.dp)
            Bone(height = 14.dp, modifier = Modifier.padding(end = 60.dp))
            Bone(120.dp, 12.dp)
        }
    }
}

private sealed interface EventLoad {
    data object Loading : EventLoad
    data object Missing : EventLoad
    data class Failed(val error: Throwable) : EventLoad
    data class Ready(val detail: EventDetail) : EventLoad
}

private enum class InfoTab(val label: Int, val icon: Int) {
    About(R.string.event_about, LucideR.drawable.lucide_ic_info),
    Rules(R.string.event_rules, LucideR.drawable.lucide_ic_scroll_text),
    Reward(R.string.event_reward, LucideR.drawable.lucide_ic_gift),
}

@Composable
private fun EventScreen(api: EventsApi, slug: String, onBack: () -> Unit) {
    var attempt by remember { mutableIntStateOf(0) }
    var load by remember(slug) { mutableStateOf<EventLoad>(EventLoad.Loading) }
    LaunchedEffect(slug, attempt) {
        try {
            load = EventLoad.Ready(api.detail(slug))
        } catch (failure: ApiError) {
            load = when {
                failure.status == 404 -> EventLoad.Missing
                load is EventLoad.Ready -> load
                else -> EventLoad.Failed(failure)
            }
        }
    }
    val context = LocalContext.current
    Column(Modifier.fillMaxSize().predictiveBack(onBack = onBack)) {
        TopBar(onBack, title = (load as? EventLoad.Ready)?.detail?.title) {
            IconButton(onClick = {
                val link = BuildConfig.API_URL.trimEnd('/') + "/events/" + slug
                context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, link), null))
            }) {
                Icon(painterResource(LucideR.drawable.lucide_ic_share_2), stringResource(R.string.share))
            }
        }
        when (val state = load) {
            EventLoad.Loading -> EventSkeleton()
            EventLoad.Missing -> Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
                modifier = Modifier.fillMaxSize().padding(24.dp),
            ) {
                Text(stringResource(R.string.event_not_found), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                OutlinedButton(onClick = onBack) { Text(stringResource(R.string.menu_events)) }
            }
            is EventLoad.Failed -> Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
                modifier = Modifier.fillMaxSize().padding(24.dp),
            ) {
                ErrorLine(eventError(state.error))
                OutlinedButton(onClick = { attempt++ }) { Text(stringResource(R.string.try_again)) }
            }
            is EventLoad.Ready -> EventView(api, state.detail, reload = { attempt++ })
        }
    }
}

@Composable
private fun EventSkeleton() {
    Skeleton(Modifier.fillMaxWidth().padding(20.dp)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.fillMaxWidth()) {
            Bone(220.dp, 36.dp)
            Bone(260.dp, 16.dp)
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                repeat(3) { Bone(height = 92.dp, shape = RoundedCornerShape(18.dp), modifier = Modifier.weight(1f)) }
            }
            Spacer(Modifier.height(12.dp))
            Bone(height = 10.dp, shape = RoundedCornerShape(50))
            Bone(240.dp, 14.dp)
        }
    }
}

@Composable
private fun EventView(api: EventsApi, detail: EventDetail, reload: () -> Unit) {
    val now = rememberClock(detail.now)
    var votesRemaining by remember(detail) { mutableStateOf(detail.votesRemaining) }
    var editing by remember { mutableStateOf<OwnSubmission?>(null) }
    var creating by remember { mutableStateOf(false) }
    var tab by rememberSaveable { mutableStateOf(InfoTab.About) }
    val stage = detail.stage
    val next = detail.next
    val kind = stage?.kind
    val viewerIn = detail.signedIn
    val own = detail.submissions.filter { it.status != SubmissionStatus.Withdrawn }
    val canSubmit = detail.open && kind == StageKind.Submission && viewerIn
    val canAdd = canSubmit && own.size < detail.maxSubmissions
    val countdown: Pair<Instant, String>? = when {
        stage != null && !detail.overridden -> stage.endsAt to stringResource(stage.kind.caption())
        stage == null && next != null -> next.startsAt to stringResource(R.string.event_caption_next, next.title.lowercase())
        else -> null
    }
    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 40.dp),
        verticalArrangement = Arrangement.spacedBy(28.dp),
        modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.navigationBars),
    ) {
        item(key = "hero") {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(28.dp), modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(detail.title, fontSize = 44.sp, lineHeight = 48.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                    if (detail.tagline.isNotBlank()) {
                        Text(
                            detail.tagline,
                            style = MaterialTheme.typography.titleMedium,
                            textAlign = TextAlign.Center,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                        )
                    }
                }
                countdown?.let { (target, caption) -> Countdown(target, now, caption) }
                Action(
                    kind = kind,
                    signedIn = viewerIn,
                    canAdd = canAdd,
                    hasEntry = canSubmit && own.isNotEmpty(),
                    votesRemaining = votesRemaining,
                    onEnter = { creating = true },
                )
                StageStepper(detail, now)
            }
        }
        item(key = "own") {
            OwnEntries(
                api = api,
                detail = detail,
                canEdit = canSubmit,
                canWithdraw = detail.open && !detail.galleryOpen,
                onEdit = { editing = it },
                onChanged = reload,
            )
        }
        if (detail.resultsPublished) {
            item(key = "results") {
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    SectionTitle(stringResource(R.string.event_results))
                    Results(api, detail)
                }
            }
        } else if (detail.galleryOpen) {
            item(key = "gallery") {
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    SectionTitle(stringResource(R.string.event_entries))
                    Gallery(
                        api = api,
                        detail = detail,
                        canVote = detail.open && kind == StageKind.Voting && viewerIn,
                        votesRemaining = votesRemaining,
                        onVotes = { votesRemaining = it.votesRemaining },
                    )
                }
            }
        }
        item(key = "info") {
            Column(
                verticalArrangement = Arrangement.spacedBy(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(cardFill()).padding(horizontal = 16.dp, vertical = 20.dp),
            ) {
                JellyRadio(items = InfoTab.entries, selected = tab, onSelect = { tab = it }) { item, on ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(painterResource(item.icon), null, Modifier.size(16.dp))
                        Text(stringResource(item.label), fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium)
                    }
                }
                val source = when (tab) {
                    InfoTab.About -> detail.description
                    InfoTab.Rules -> detail.rules
                    InfoTab.Reward -> detail.reward
                }
                Box(Modifier.fillMaxWidth()) {
                    PostTextView(
                        postId = "event-${detail.id}-${tab.name}",
                        content = source,
                        mentions = emptyList(),
                        topics = emptyList(),
                        style = MaterialTheme.typography.bodyLarge,
                        collapsible = false,
                    )
                }
            }
        }
    }
    if (creating || editing != null) {
        EntryFormSheet(
            api = api,
            detail = detail,
            submission = editing,
            onDismiss = {
                creating = false
                editing = null
            },
            onSaved = {
                creating = false
                editing = null
                reload()
            },
        )
    }
}

@Composable
private fun Action(kind: StageKind?, signedIn: Boolean, canAdd: Boolean, hasEntry: Boolean, votesRemaining: Int?, onEnter: () -> Unit) {
    when {
        kind == StageKind.Submission && !signedIn -> Pill(stringResource(R.string.event_sign_in_to_enter))
        canAdd -> Button(onClick = onEnter, contentPadding = PaddingValues(horizontal = 32.dp), modifier = Modifier.height(54.dp)) {
            Icon(painterResource(LucideR.drawable.lucide_ic_pen_line), null, Modifier.size(20.dp))
            Text(stringResource(R.string.event_enter), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 10.dp))
        }
        hasEntry -> Pill(stringResource(R.string.event_entry_in))
        kind == StageKind.Review -> Pill(stringResource(R.string.event_reviewing))
        kind == StageKind.Voting && !signedIn -> Pill(stringResource(R.string.event_sign_in_to_vote))
        kind == StageKind.Voting && votesRemaining != null -> Pill(pluralStringResource(R.plurals.event_votes_left, votesRemaining, votesRemaining)) {
            Icon(painterResource(LucideR.drawable.lucide_ic_heart), null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
        }
    }
}
