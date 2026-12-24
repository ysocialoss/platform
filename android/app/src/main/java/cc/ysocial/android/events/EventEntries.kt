package cc.ysocial.android.events

import cc.ysocial.shared.contract.VoteSummary
import cc.ysocial.shared.contract.EventImage
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cc.ysocial.android.R
import cc.ysocial.android.post.PostTextView
import cc.ysocial.android.ui.components.Bone
import cc.ysocial.android.ui.components.Skeleton
import cc.ysocial.android.ui.components.UserAvatar
import cc.ysocial.shared.network.ApiError
import com.composables.icons.lucide.R as LucideR
import kotlinx.coroutines.launch

private val VoteRed = Color(0xFFF43F5E)
private val Gold = Color(0xFFFBBF24)
private val GoldInk = Color(0xFF451A03)

private data class EntryParts(
    val pictures: List<Pair<EventField, EventImage>>,
    val heading: EventField?,
    val rest: List<EventField>,
)

private fun split(fields: List<EventField>, data: Map<String, EntryValue>, images: List<EventImage>): EntryParts {
    val pictures = fields.filter { it.type == FieldType.Image }.mapNotNull { field ->
        val id = (data[field.key] as? EntryValue.Text)?.value
        images.firstOrNull { it.id == id }?.let { field to it }
    }
    val heading = fields.firstOrNull { it.type == FieldType.Text && (data[it.key] as? EntryValue.Text)?.value?.isNotEmpty() == true }
    val rest = fields.filter { field ->
        if (field.type == FieldType.Image || field == heading) return@filter false
        when (val value = data[field.key]) {
            null -> false
            is EntryValue.Text -> value.value.isNotEmpty()
            is EntryValue.Flag -> field.type != FieldType.Checkbox || value.value
        }
    }
    return EntryParts(pictures, heading, rest)
}

@Composable
internal fun EntryContent(
    api: EventsClient,
    slug: String,
    fields: List<EventField>,
    data: Map<String, EntryValue>,
    images: List<EventImage>,
    entryId: String,
    content: @Composable () -> Unit,
) {
    val parts = remember(fields, data, images) { split(fields, data, images) }
    val uri = LocalUriHandler.current
    parts.pictures.forEach { (field, image) ->
        EventPicture(api.imageUrl(slug, image.id), image, description = field.label)
    }
    Column(verticalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.fillMaxWidth().padding(18.dp)) {
        parts.heading?.let { field ->
            Text((data[field.key] as EntryValue.Text).value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        }
        content()
        parts.rest.forEach { field ->
            val value = data[field.key]
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(field.label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                val text = when (value) {
                    is EntryValue.Text -> value.value
                    is EntryValue.Flag -> stringResource(R.string.event_yes)
                    null -> ""
                }
                when (field.type) {
                    FieldType.LongText -> PostTextView(
                        postId = "event-$entryId-${field.key}",
                        content = text,
                        mentions = emptyList(),
                        topics = emptyList(),
                        style = MaterialTheme.typography.bodyMedium,
                        collapsible = false,
                    )
                    FieldType.Url -> Text(
                        text,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary,
                        textDecoration = TextDecoration.Underline,
                        modifier = Modifier.clickable { runCatching { uri.openUri(text) } },
                    )
                    else -> Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f))
                }
            }
        }
    }
}

@Composable
internal fun EntryCard(
    api: EventsClient,
    slug: String,
    fields: List<EventField>,
    item: GalleryItem,
    vote: VoteAction? = null,
) {
    val first = item.place == 1
    Column(Modifier.fillMaxWidth().clip(CardShape).background(cardFill(strong = first))) {
        EntryContent(api, slug, fields, item.data, item.images, item.id) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                item.place?.let { place ->
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.size(32.dp).clip(CircleShape).background(if (first) Gold else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f)),
                    ) {
                        if (first) {
                            Icon(painterResource(LucideR.drawable.lucide_ic_trophy), stringResource(R.string.event_first_place), tint = GoldInk, modifier = Modifier.size(16.dp))
                        } else {
                            Text(place.toString(), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
                val author = item.author
                if (author != null) {
                    UserAvatar(author.avatarUrl, Modifier.size(28.dp), name = author.displayName.ifBlank { author.handle })
                    Text(
                        author.displayName.ifBlank { author.handle },
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    Text(
                        stringResource(R.string.event_anonymous),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                }
                item.votes?.let { votes ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(painterResource(LucideR.drawable.lucide_ic_heart), null, tint = VoteRed, modifier = Modifier.size(16.dp))
                        Text(votes.toString(), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    }
                }
            }
            item.note?.let { note ->
                Text(
                    note,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.07f)).padding(horizontal = 16.dp, vertical = 12.dp),
                )
            }
            if (vote != null) {
                val icon = painterResource(if (item.voted) R.drawable.ic_heart_filled else LucideR.drawable.lucide_ic_heart)
                val label = stringResource(if (item.voted) R.string.event_voted else R.string.event_vote)
                if (item.voted) {
                    FilledTonalButton(onClick = vote.onToggle, enabled = !vote.busy, modifier = Modifier.fillMaxWidth().height(48.dp)) {
                        Icon(icon, null, Modifier.size(18.dp))
                        Text(label, Modifier.padding(start = 8.dp))
                    }
                } else {
                    Button(onClick = vote.onToggle, enabled = vote.enabled && !vote.busy, modifier = Modifier.fillMaxWidth().height(48.dp)) {
                        Icon(icon, null, Modifier.size(18.dp))
                        Text(label, Modifier.padding(start = 8.dp))
                    }
                }
            }
        }
    }
}

internal class VoteAction(val enabled: Boolean, val busy: Boolean, val onToggle: () -> Unit)

@Composable
internal fun EntrySkeleton() {
    Skeleton(Modifier.fillMaxWidth().clip(CardShape).background(cardFill())) {
        Bone(height = 220.dp, shape = RoundedCornerShape(0.dp))
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Bone(160.dp, 18.dp)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Bone(28.dp, 28.dp, shape = RoundedCornerShape(30))
                Bone(96.dp, 12.dp)
            }
        }
    }
}

@Composable
internal fun Gallery(
    api: EventsClient,
    detail: EventDetail,
    canVote: Boolean,
    votesRemaining: Int?,
    onVotes: (VoteSummary) -> Unit,
) {
    val slug = detail.slug
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    var items by remember(slug) { mutableStateOf<List<GalleryItem>?>(null) }
    var total by remember(slug) { mutableStateOf(0) }
    var page by remember(slug) { mutableStateOf(1) }
    var error by remember(slug) { mutableStateOf<Throwable?>(null) }
    var busy by remember(slug) { mutableStateOf<String?>(null) }
    var loadingMore by remember(slug) { mutableStateOf(false) }
    LaunchedEffect(slug) {
        try {
            val first = api.gallery(slug, 1)
            items = first.items
            total = first.total
        } catch (failure: ApiError) {
            error = failure
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
        error?.let { ErrorLine(eventError(it)) }
        val shown = items
        when {
            shown == null && error == null -> repeat(2) { EntrySkeleton() }
            shown != null && shown.isEmpty() -> EmptyCard(stringResource(R.string.event_no_entries))
        }
        shown?.forEach { item ->
            EntryCard(
                api = api,
                slug = slug,
                fields = detail.fields,
                item = item,
                vote = if (canVote && !item.own) {
                    VoteAction(
                        enabled = item.voted || votesRemaining != 0,
                        busy = busy == item.id,
                        onToggle = {
                            haptics.performHapticFeedback(if (item.voted) HapticFeedbackType.ToggleOff else HapticFeedbackType.ToggleOn)
                            busy = item.id
                            error = null
                            scope.launch {
                                try {
                                    val summary = api.vote(slug, item.id, on = !item.voted)
                                    items = items?.map { entry ->
                                        if (entry.id != item.id) entry
                                        else entry.copy(voted = !item.voted, votes = entry.votes?.let { (it + if (item.voted) -1 else 1).coerceAtLeast(0) })
                                    }
                                    onVotes(summary)
                                } catch (failure: ApiError) {
                                    error = failure
                                } finally {
                                    busy = null
                                }
                            }
                        },
                    )
                } else {
                    null
                },
            )
        }
        if (shown != null && shown.size < total) {
            OutlinedButton(
                onClick = {
                    loadingMore = true
                    scope.launch {
                        try {
                            val next = api.gallery(slug, page + 1)
                            val known = items.orEmpty().map { it.id }.toSet()
                            items = items.orEmpty() + next.items.filter { it.id !in known }
                            total = next.total
                            page = next.page
                        } catch (failure: ApiError) {
                            error = failure
                        } finally {
                            loadingMore = false
                        }
                    }
                },
                enabled = !loadingMore,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            ) { Text(stringResource(R.string.event_show_more)) }
        }
    }
}

@Composable
internal fun Results(api: EventsClient, detail: EventDetail) {
    var results by remember(detail.slug) { mutableStateOf<List<GalleryItem>?>(null) }
    var error by remember(detail.slug) { mutableStateOf<Throwable?>(null) }
    LaunchedEffect(detail.slug) {
        try {
            results = api.results(detail.slug)
        } catch (failure: ApiError) {
            error = failure
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
        val failure = error
        val shown = results
        when {
            failure != null -> ErrorLine(eventError(failure))
            shown == null -> repeat(2) { EntrySkeleton() }
            else -> shown.forEach { EntryCard(api, detail.slug, detail.fields, it) }
        }
    }
}

@Composable
internal fun OwnEntries(
    api: EventsClient,
    detail: EventDetail,
    canEdit: Boolean,
    canWithdraw: Boolean,
    onEdit: (OwnSubmission) -> Unit,
    onChanged: () -> Unit,
) {
    val active = detail.submissions.filter { it.status != SubmissionStatus.Withdrawn }
    if (active.isEmpty()) return
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf<Throwable?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        SectionTitle(pluralStringResource(R.plurals.event_your_entries, active.size))
        active.forEach { entry ->
            Column(Modifier.fillMaxWidth().clip(CardShape).background(cardFill())) {
                EntryContent(api, detail.slug, detail.fields, entry.data, entry.images, entry.id) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        StatusBadge(entry.status)
                        Box(Modifier.weight(1f))
                        if (canEdit) {
                            OutlinedButton(onClick = { onEdit(entry) }, contentPadding = ButtonDefaults.ButtonWithIconContentPadding) {
                                Icon(painterResource(LucideR.drawable.lucide_ic_pencil), null, Modifier.size(16.dp))
                                Text(stringResource(R.string.event_edit), Modifier.padding(start = 6.dp))
                            }
                        }
                        if (canWithdraw) {
                            TextButton(
                                onClick = {
                                    busy = entry.id
                                    error = null
                                    scope.launch {
                                        try {
                                            api.withdraw(detail.slug, entry.id)
                                            onChanged()
                                        } catch (failure: ApiError) {
                                            error = failure
                                        } finally {
                                            busy = null
                                        }
                                    }
                                },
                                enabled = busy != entry.id,
                            ) {
                                Icon(painterResource(LucideR.drawable.lucide_ic_undo_2), null, Modifier.size(16.dp))
                                Text(stringResource(R.string.event_withdraw), Modifier.padding(start = 6.dp))
                            }
                        }
                    }
                    if (entry.status == SubmissionStatus.Rejected && !entry.feedback.isNullOrBlank()) {
                        Text(
                            entry.feedback,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(MaterialTheme.colorScheme.error.copy(alpha = 0.1f))
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                        )
                    }
                }
            }
        }
        error?.let { ErrorLine(eventError(it)) }
    }
}

@Composable
private fun StatusBadge(status: SubmissionStatus) {
    val scheme = MaterialTheme.colorScheme
    val (fill, ink) = when (status) {
        SubmissionStatus.Approved -> scheme.primary to scheme.onPrimary
        SubmissionStatus.Rejected -> scheme.error.copy(alpha = 0.12f) to scheme.error
        else -> scheme.onSurface.copy(alpha = 0.08f) to scheme.onSurface
    }
    val label = when (status) {
        SubmissionStatus.Pending -> R.string.event_status_pending
        SubmissionStatus.Approved -> R.string.event_status_approved
        SubmissionStatus.Rejected -> R.string.event_status_rejected
        SubmissionStatus.Withdrawn -> R.string.event_status_withdrawn
    }
    Text(
        stringResource(label),
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
        color = ink,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(fill).padding(horizontal = 10.dp, vertical = 4.dp),
    )
}

@Composable
internal fun ErrorLine(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
}

@Composable
internal fun EmptyCard(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().clip(CardShape).background(cardFill()).padding(32.dp),
        textAlign = TextAlign.Center,
    )
}
