package cc.ysocial.android.events

import cc.ysocial.shared.contract.EventPhase
import cc.ysocial.shared.contract.EventImage
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cc.ysocial.android.R
import cc.ysocial.android.post.rememberBlurhash
import cc.ysocial.android.ui.errorMessage
import cc.ysocial.shared.network.ApiError
import coil3.compose.AsyncImage
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.delay

internal val LiveGreen: Color
    @Composable get() = if (isSystemInDarkTheme()) Color(0xFF3FD978) else Color(0xFF14A04A)

internal val ReachedGreen = Color(0xFF3FD978)

internal val CardShape = RoundedCornerShape(24.dp)

@Composable
internal fun cardFill(strong: Boolean = false) = MaterialTheme.colorScheme.onSurface.copy(alpha = if (strong) 0.09f else 0.05f)

@Composable
internal fun rememberClock(serverNow: Instant): Long {
    val offset = remember(serverNow) { serverNow.toEpochMilli() - System.currentTimeMillis() }
    var now by remember { mutableLongStateOf(System.currentTimeMillis() + offset) }
    LaunchedEffect(offset) {
        while (true) {
            now = System.currentTimeMillis() + offset
            delay(1_000L - System.currentTimeMillis() % 1_000L)
        }
    }
    return now
}

private fun pattern(skeleton: String) =
    DateTimeFormatter.ofPattern(android.text.format.DateFormat.getBestDateTimePattern(Locale.getDefault(), skeleton))
        .withZone(ZoneId.systemDefault())

private fun crossesYears(from: Instant, to: Instant): Boolean {
    val zone = ZoneId.systemDefault()
    return from.atZone(zone).year != to.atZone(zone).year
}

@Composable
internal fun dateRange(from: Instant, to: Instant): String {
    val format = pattern(if (crossesYears(from, to)) "yMMMd" else "MMMd")
    return stringResource(R.string.events_range, format.format(from), format.format(to))
}

@Composable
internal fun dateTimeRange(from: Instant, to: Instant): String {
    val format = pattern(if (crossesYears(from, to)) "yMMMdjmm" else "MMMdjmm")
    return stringResource(R.string.events_range, format.format(from), format.format(to))
}

@StringRes
internal fun StageKind.summary(): Int = when (this) {
    StageKind.Info -> R.string.event_summary_info
    StageKind.Submission -> R.string.event_summary_submission
    StageKind.Review -> R.string.event_summary_review
    StageKind.Voting -> R.string.event_summary_voting
    StageKind.Results -> R.string.event_summary_results
}

@StringRes
internal fun StageKind.caption(): Int = when (this) {
    StageKind.Info -> R.string.event_caption_info
    StageKind.Submission -> R.string.event_caption_submission
    StageKind.Review -> R.string.event_caption_review
    StageKind.Voting -> R.string.event_caption_voting
    StageKind.Results -> R.string.event_caption_results
}

@Composable
internal fun eventError(failure: Throwable): String {
    val code = (failure as? ApiError)?.code
    val known = when (code) {
        "event_not_found" -> R.string.event_error_not_found
        "event_closed" -> R.string.event_error_closed
        "gallery_not_open" -> R.string.event_error_gallery
        "submissions_closed" -> R.string.event_error_submissions_closed
        "voting_closed" -> R.string.event_error_voting_closed
        "submission_limit_reached" -> R.string.event_error_limit
        "submission_locked" -> R.string.event_error_locked
        "submission_not_found" -> R.string.event_error_entry_gone
        "submission_withdrawn" -> R.string.event_error_withdrawn
        "invalid_event_submission" -> R.string.event_error_invalid
        "invalid_event_image" -> R.string.event_error_image_gone
        "event_image_limit" -> R.string.event_error_image_limit
        "own_submission" -> R.string.event_error_own
        "vote_limit_reached" -> R.string.event_error_vote_limit
        "account_too_new" -> R.string.event_error_too_new
        "results_not_published" -> R.string.event_error_no_results
        "invalid_post_image" -> R.string.event_image_type
        "post_image_rejected" -> R.string.event_error_image_rejected
        else -> null
    }
    return if (known != null) stringResource(known) else errorMessage(failure)
}

@Composable
internal fun EventPicture(url: String, image: EventImage, modifier: Modifier = Modifier, maxHeight: Dp = 420.dp, description: String? = null) {
    val placeholder = rememberBlurhash(image.blurhash)
    val ratio = (image.width.toFloat() / image.height.coerceAtLeast(1)).coerceIn(0.4f, 4f)
    AsyncImage(
        model = url,
        contentDescription = description,
        placeholder = placeholder,
        contentScale = ContentScale.Crop,
        modifier = modifier.fillMaxWidth().heightIn(max = maxHeight).aspectRatio(ratio),
    )
}

@Composable
internal fun Countdown(target: Instant, now: Long, caption: String) {
    val total = ((target.toEpochMilli() - now) / 1000).coerceAtLeast(0)
    if (total == 0L) return
    val days = total / 86_400
    val hours = (total % 86_400) / 3600
    val minutes = (total % 3600) / 60
    val seconds = total % 60
    val parts = buildList {
        if (days > 0) add(days to R.plurals.event_unit_days)
        if (days > 0 || hours > 0) add(hours to R.plurals.event_unit_hours)
        add(minutes to R.plurals.event_unit_minutes)
        add(seconds to R.plurals.event_unit_seconds)
    }
    val labels = parts.map { (value, unit) -> value to pluralStringResource(unit, value.toInt()) }
    val spoken = labels.joinToString(", ") { (value, unit) -> "$value $unit" }
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.fillMaxWidth()) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = "$caption: $spoken" },
        ) {
            labels.forEachIndexed { index, (value, unit) ->
                CountdownTile(value, unit, emphasis = index == 0, modifier = Modifier.weight(1f))
            }
        }
        Text(caption, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f))
    }
}

@Composable
private fun CountdownTile(value: Long, unit: String, emphasis: Boolean, modifier: Modifier) {
    val scheme = MaterialTheme.colorScheme
    val fill = if (emphasis) scheme.onSurface else scheme.onSurface.copy(alpha = 0.07f)
    val ink = if (emphasis) scheme.surface else scheme.onSurface
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = modifier.clip(RoundedCornerShape(18.dp)).background(fill).padding(top = 18.dp, bottom = 14.dp),
    ) {
        Row {
            value.toString().padStart(2, '0').forEachIndexed { index, char ->
                AnimatedContent(
                    targetState = char,
                    transitionSpec = {
                        (slideInVertically(tween(420)) { -it / 3 } + fadeIn(tween(420)))
                            .togetherWith(slideOutVertically(tween(420)) { it / 3 } + fadeOut(tween(300)))
                    },
                    label = "digit$index",
                ) { digit ->
                    Text(
                        digit.toString(),
                        color = ink,
                        fontSize = 40.sp,
                        lineHeight = 40.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.width(25.dp),
                    )
                }
            }
        }
        Text(unit, color = ink.copy(alpha = 0.7f), style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun StageStepper(detail: EventDetail, now: Long) {
    val stages = detail.stages
    if (stages.isEmpty()) return
    val current = stages.indexOfFirst { it.id == detail.currentStageId }
    val scheme = MaterialTheme.colorScheme
    fun reached(index: Int) = if (current == -1) stages[index].endsAt.toEpochMilli() <= now else index <= current
    val stage = stages.getOrNull(current)
    val next = detail.next
    val description = when {
        stage != null -> stage.blurb.ifBlank { stringResource(stage.kind.summary()) }
        next != null -> stringResource(R.string.event_next_up, next.title)
        detail.phase == EventPhase.Ended -> stringResource(R.string.event_ended)
        else -> ""
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp), modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            stages.forEachIndexed { index, item ->
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(10.dp)
                            .clip(RoundedCornerShape(50))
                            .background(if (reached(index)) ReachedGreen else scheme.onSurface.copy(alpha = 0.15f)),
                    )
                    Text(
                        item.title,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = if (index == current) FontWeight.SemiBold else FontWeight.Normal,
                        color = when {
                            index == current -> scheme.onSurface
                            reached(index) -> scheme.onSurface.copy(alpha = 0.8f)
                            else -> scheme.onSurface.copy(alpha = 0.5f)
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
        if (description.isNotEmpty() || stage != null) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (description.isNotEmpty()) {
                    Text(description, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center, color = scheme.onSurface.copy(alpha = 0.85f))
                }
                if (stage != null) {
                    Text(dateTimeRange(stage.startsAt, stage.endsAt), style = MaterialTheme.typography.bodyMedium, color = scheme.onSurface.copy(alpha = 0.6f))
                }
            }
        }
    }
}

@Composable
internal fun Pill(text: String, modifier: Modifier = Modifier, leading: @Composable (() -> Unit)? = null) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier
            .height(52.dp)
            .clip(RoundedCornerShape(50))
            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.07f))
            .padding(horizontal = 22.dp),
    ) {
        leading?.invoke()
        Text(text, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
    }
}

@Composable
internal fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold, modifier = modifier)
}
