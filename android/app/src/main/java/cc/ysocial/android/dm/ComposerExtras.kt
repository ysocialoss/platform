package cc.ysocial.android.dm

import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.imePadding
import cc.ysocial.android.ui.components.Button
import cc.ysocial.android.ui.components.Sheet
import cc.ysocial.android.ui.components.AppTextField
import cc.ysocial.android.ui.theme.Corners
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import cc.ysocial.android.ui.components.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import cc.ysocial.android.R
import cc.ysocial.android.ui.components.Waveform
import cc.ysocial.android.ui.components.clock
import cc.ysocial.shared.api.GifItem
import cc.ysocial.shared.api.GifsApi
import cc.ysocial.shared.dm.DmPayload
import cc.ysocial.shared.dm.MessageGif
import cc.ysocial.shared.dm.MessagePoll
import cc.ysocial.shared.network.MediaUrl
import coil3.compose.AsyncImage
import com.composables.icons.lucide.R as LucideR
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter

/** Searches GIFs (trending when the search is empty) and sends the one tapped. */
@Composable
fun GifPickerSheet(gifs: GifsApi, baseUrl: String, onPick: (MessageGif) -> Unit, onDismiss: () -> Unit) {
    GifSearchSheet(gifs, baseUrl, onDismiss = onDismiss, onPick = { item ->
        onPick(MessageGif(item.url, item.previewUrl.takeIf { it.startsWith("https://") }, item.title.take(200), item.width, item.height))
    })
}

/** Searches GIFs (trending when the search is empty) and picks the one tapped. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GifSearchSheet(gifs: GifsApi, baseUrl: String, onPick: (GifItem) -> Unit, onDismiss: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val items = remember { mutableStateListOf<GifItem>() }
    var page by remember { mutableIntStateOf(1) }
    var hasNext by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val grid = rememberLazyStaggeredGridState()

    suspend fun load(reset: Boolean) {
        loading = true
        error = null
        try {
            val next = if (reset) 1 else page + 1
            val result = gifs.search(query, next)
            if (reset) items.clear()
            items += result.items.filter { item -> items.none { it.id == item.id } }
            page = next
            hasNext = result.hasNext
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (failure: Exception) {
            error = dmErrorMessage(failure)
        } finally {
            loading = false
        }
    }

    LaunchedEffect(query) {
        delay(if (query.isEmpty()) 0 else 350)
        load(reset = true)
    }
    LaunchedEffect(grid) {
        snapshotFlow { grid.layoutInfo.visibleItemsInfo.maxOfOrNull { it.index } ?: 0 }
            .distinctUntilChanged()
            .filter { it >= items.size - 6 && hasNext && !loading && items.isNotEmpty() }
            .collect { load(reset = false) }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
            AppTextField(
                value = query,
                onValueChange = { query = it.take(100) },
                placeholder = { Text(stringResource(R.string.dm_search_gifs)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(8.dp)) }
            // A masonry grid like the web's: each GIF keeps its own shape, in the shortest column.
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                LazyVerticalStaggeredGrid(
                    columns = StaggeredGridCells.Fixed(if (maxWidth >= 400.dp) 3 else 2),
                    state = grid,
                    contentPadding = PaddingValues(vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalItemSpacing = 8.dp,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 300.dp, max = 560.dp),
                ) {
                    items(items, key = { it.id }) { item ->
                        AsyncImage(
                            model = MediaUrl.gif(baseUrl, item.previewUrl) ?: MediaUrl.gif(baseUrl, item.url),
                            contentDescription = item.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(gifRatio(item))
                                .clip(Corners.md)
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .clickable { onPick(item) },
                        )
                    }
                }
            }
            if (loading) {
                Box(Modifier.fillMaxWidth().padding(8.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(24.dp)) }
            }
            val uris = LocalUriHandler.current
            Image(
                painterResource(R.drawable.powered_by_klipy),
                contentDescription = stringResource(R.string.dm_gifs_by_klipy),
                modifier = Modifier
                    .padding(top = 4.dp, bottom = 16.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .clickable { uris.openUri("https://klipy.com") }
                    .padding(vertical = 2.dp)
                    .height(20.dp),
            )
        }
    }
}

/** A GIF's width over its height, guessed like the web's grid when the search didn't say. */
private fun gifRatio(item: GifItem): Float {
    val width = item.width?.takeIf { it > 0 } ?: 220
    val height = item.height?.takeIf { it > 0 } ?: 165
    return (width.toFloat() / height).coerceIn(0.25f, 4f)
}

/** A question with 2 to 6 answers. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PollDialog(group: Boolean, onCreate: (MessagePoll) -> Unit, onDismiss: () -> Unit) {
    var title by rememberSaveable { mutableStateOf("") }
    val options = remember { mutableStateListOf("", "") }
    val cleaned = options.map { it.trim() }
    val filled = cleaned.filter { it.isNotEmpty() }
    val unique = filled.map { it.lowercase() }.distinct().size == filled.size
    val valid = title.isNotBlank() && filled.size == cleaned.size && filled.size >= 2 && unique
    Sheet(onDismiss = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .navigationBarsPadding()
                .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.dm_poll_create), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                IconButton(onClick = onDismiss) { Icon(painterResource(LucideR.drawable.lucide_ic_x), stringResource(R.string.close), Modifier.size(18.dp)) }
            }
            Text(
                stringResource(if (group) R.string.dm_poll_hint_group else R.string.dm_poll_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            AppTextField(
                value = title,
                onValueChange = { title = it.take(DmPayload.POLL_TITLE) },
                placeholder = { Text(stringResource(R.string.dm_poll_ask)) },
                modifier = Modifier.fillMaxWidth(),
            )
            options.forEachIndexed { index, option ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AppTextField(
                        value = option,
                        onValueChange = { options[index] = it.take(DmPayload.POLL_OPTION) },
                        placeholder = { Text(stringResource(R.string.dm_poll_option, index + 1)) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    if (options.size > 2) {
                        IconButton(onClick = { options.removeAt(index) }) {
                            Icon(painterResource(LucideR.drawable.lucide_ic_x), stringResource(R.string.dm_remove_option), Modifier.size(18.dp))
                        }
                    }
                }
            }
            if (!unique) Text(stringResource(R.string.dm_poll_unique), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            Spacer(Modifier.height(4.dp))
            Button(onClick = { onCreate(MessagePoll(title.trim(), cleaned)) }, enabled = valid, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.dm_poll_send))
            }
            TextButton(onClick = { options += "" }, enabled = options.size < DmPayload.POLL_OPTIONS, modifier = Modifier.fillMaxWidth()) {
                Icon(painterResource(LucideR.drawable.lucide_ic_plus), null, Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.dm_add_option))
            }
        }
    }
}

/** Shown instead of the text field while recording: a live level, the time, cancel and send. */
@Composable
fun RecordingBar(recorder: VoiceRecorder, onCancel: () -> Unit, onSend: () -> Unit) {
    val levels = remember { mutableStateListOf<Double>().apply { repeat(40) { add(0.0) } } }
    var seconds by remember { mutableIntStateOf(0) }
    LaunchedEffect(recorder) {
        while (true) {
            delay(100)
            levels.removeAt(0)
            levels += recorder.sample()
            seconds = recorder.elapsedSeconds
            if (seconds >= recorder.maxSeconds) {
                onSend()
                break
            }
        }
    }
    Row(modifier = Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onCancel) { Icon(painterResource(LucideR.drawable.lucide_ic_trash_2), stringResource(R.string.dm_discard_recording)) }
        Box(Modifier.size(10.dp).clip(CircleShape).background(MaterialTheme.colorScheme.error))
        Spacer(Modifier.width(8.dp))
        Text(clock(seconds), style = MaterialTheme.typography.labelLarge)
        Spacer(Modifier.width(12.dp))
        Waveform(levels.toList(), 1f, MaterialTheme.colorScheme.primary, Modifier.weight(1f).height(28.dp))
        IconButton(onClick = onSend) {
            Icon(painterResource(LucideR.drawable.lucide_ic_send_horizontal), stringResource(R.string.send), tint = MaterialTheme.colorScheme.primary)
        }
    }
}
