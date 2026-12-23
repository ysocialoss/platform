package cc.ysocial.android.dm

import androidx.compose.foundation.content.contentReceiver
import androidx.compose.foundation.content.consume
import androidx.compose.foundation.content.ReceiveContentListener
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.togetherWith
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleOut
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.AnimatedContent
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.animation.scaleIn
import androidx.compose.animation.fadeIn
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.AnimatedVisibility
import androidx.activity.result.PickVisualMediaRequest
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.window.Popup
import androidx.core.content.ContextCompat
import cc.ysocial.android.R
import cc.ysocial.android.post.composer.ImageCropDialog
import cc.ysocial.android.post.composer.MentionSuggestions
import cc.ysocial.android.ui.components.ActionMenuItem
import cc.ysocial.android.ui.components.ActionMenuSheet
import cc.ysocial.android.ui.components.Waveform
import cc.ysocial.android.ui.components.caretBrush
import cc.ysocial.android.ui.components.clock
import cc.ysocial.shared.composer.MentionQuery
import cc.ysocial.shared.dm.ConversationContext
import cc.ysocial.shared.dm.DmPayload
import coil3.compose.AsyncImage
import com.composables.icons.lucide.R as LucideR
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val BoxShape = RoundedCornerShape(24.dp)
private const val MAX_FILES = 10
private const val BARS = 40

private class PlusOption(val label: String, @DrawableRes val icon: Int, val onPick: () -> Unit)

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun Composer(thread: ThreadController, context: ConversationContext, dm: DmController, onTyping: () -> Unit) {
    val appContext = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    val draft = remember(context.id) { dm.draft(context.id) }
    val field = rememberSaveable(context.id, saver = TextFieldState.Saver) { TextFieldState(draft.text) }
    val text = field.text.toString()
    val attached = draft.files
    var cropping by remember { mutableStateOf<Int?>(null) }
    fun write(value: String) = field.setTextAndPlaceCursorAtEnd(value)
    var lastTyping by remember { mutableLongStateOf(0L) }
    var menu by remember { mutableStateOf(false) }
    var gifs by remember { mutableStateOf(false) }
    var poll by remember { mutableStateOf(false) }
    var recorder by remember { mutableStateOf<VoiceRecorder?>(null) }
    var locked by remember { mutableStateOf(false) }
    var drag by remember { mutableStateOf(Offset.Zero) }
    var holdHint by remember { mutableStateOf(false) }
    var pickError by remember { mutableStateOf<String?>(null) }
    val editing = thread.editing
    val replying = thread.replyingTo
    val onInput by rememberUpdatedState { value: String ->
        if (editing == null) {
            draft.text = value
            val now = System.currentTimeMillis()
            if (value.isNotBlank() && now - lastTyping > 2_500) {
                lastTyping = now
                onTyping()
            }
        }
    }
    val input = remember { InputTransformation { onInput(asCharSequence().toString()) } }

    LaunchedEffect(editing?.id) {
        if (editing != null) write(editing.payload?.text.orEmpty()) else if (text != draft.text) write(draft.text)
    }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(replying?.id, editing?.id) {
        if (replying != null || editing != null) {
            runCatching { focus.requestFocus() }
            keyboard?.show()
        }
    }
    LaunchedEffect(holdHint) {
        if (holdHint) {
            delay(2_000)
            holdHint = false
        }
    }

    fun pick(uris: List<Uri>) {
        if (uris.isEmpty()) return
        scope.launch {
            try {
                val files = uris.take((MAX_FILES - draft.files.size).coerceAtLeast(0)).map { DmMedia.read(appContext, it, asPhoto = true) }
                pickError = null
                draft.files = draft.files + files
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                pickError = failure.message ?: appContext.getString(R.string.dm_file_unreadable)
            }
        }
    }
    val paste = ReceiveContentListener { content ->
        val images = mutableListOf<Uri>()
        val rest = content.consume { item -> item.uri?.takeIf { editing == null && DmMedia.isPhoto(appContext, it) }?.let(images::add) == true }
        pick(images)
        rest
    }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { pick(it) }
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(MAX_FILES)) { pick(it) }
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) pickError = appContext.getString(R.string.dm_microphone_needed)
    }

    fun startRecording(): Boolean {
        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            micPermission.launch(Manifest.permission.RECORD_AUDIO)
            return false
        }
        return try {
            recorder = VoiceRecorder(appContext).also { it.start() }
            locked = false
            pickError = null
            true
        } catch (_: Exception) {
            recorder = null
            pickError = appContext.getString(R.string.dm_recording_failed)
            false
        }
    }
    fun discardRecording() {
        recorder?.cancel()
        recorder = null
        locked = false
    }
    fun sendRecording() {
        val active = recorder ?: return
        val voice = active.finish()
        recorder = null
        locked = false
        haptics.performHapticFeedback(HapticFeedbackType.Confirm)
        if (voice != null) thread.sendVoice(voice) else pickError = appContext.getString(R.string.dm_recording_failed)
    }
    DisposableEffect(Unit) { onDispose { recorder?.cancel() } }

    val encoded = (editing?.payload?.copy(text = text.trim()) ?: DmPayload(text.trim(), replying?.id)).encode()
    val tooLong = encoded.encodeToByteArray().size > ThreadController.BYTE_LIMIT
    val canSend = !tooLong &&
        (text.isNotBlank() || (if (editing == null) attached.isNotEmpty() else editing.payload?.copy(text = "")?.hasContent == true))
    val recording = recorder

    val options = listOf(
        PlusOption(stringResource(R.string.dm_image), LucideR.drawable.lucide_ic_image_plus) {
            imagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        },
        PlusOption("GIF", LucideR.drawable.lucide_ic_image) { gifs = true },
        PlusOption(stringResource(R.string.dm_poll), LucideR.drawable.lucide_ic_list_checks) { poll = true },
        PlusOption(stringResource(R.string.dm_upload_file), LucideR.drawable.lucide_ic_paperclip) { filePicker.launch("*/*") },
    )

    Column(Modifier.fillMaxWidth()) {
        pickError?.let { Text(it, color = colors.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp)) }
        val mention = if (context.isGroup && field.selection.collapsed) MentionQuery.at(text, field.selection.start) else null
        val people = if (mention == null) emptyList() else context.others.map { it.toUser() }.filter { person ->
            person.handle.startsWith(mention.query, ignoreCase = true) ||
                person.displayName.split(' ').any { it.startsWith(mention.query, ignoreCase = true) }
        }
        if (mention != null && people.isNotEmpty()) {
            Box(Modifier.padding(horizontal = 8.dp)) {
                MentionSuggestions(people, onPick = { person ->
                    val done = mention.complete(text, person.handle)
                    field.edit {
                        replace(0, length, done.text)
                        selection = TextRange(done.caret)
                    }
                    if (editing == null) draft.text = done.text
                })
            }
        }
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp)
                .clip(BoxShape)
                .background(colors.surfaceContainerHigh),
        ) {
            Column(Modifier.animateContentSize(tween(140))) {
                when {
                    editing != null -> ComposerContext(
                        title = buildAnnotatedString { append(stringResource(R.string.dm_editing)) },
                        summary = editing.payload?.summary().orEmpty(),
                        onClose = thread::stopEditing,
                    )
                    replying != null -> {
                        val name = context.nameOf(replying.senderId) ?: stringResource(R.string.someone)
                        ComposerContext(
                            title = buildAnnotatedString {
                                append(stringResource(R.string.dm_replying_to))
                                append(" ")
                                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = colors.onSurface)) { append(name) }
                            },
                            summary = replying.payload?.summary().orEmpty(),
                            onClose = { thread.replyingTo = null },
                        )
                    }
                }
            }
            if (attached.isNotEmpty() && editing == null && recording == null) {
                AttachmentStrip(
                    files = attached,
                    onCrop = { cropping = it },
                    onRemove = { index -> draft.files = draft.files.filterIndexed { at, _ -> at != index } },
                )
            }
            Row(
                Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (recording != null) {
                    RecordingContent(recording, locked, drag, onDiscard = ::discardRecording, onLimit = ::sendRecording, modifier = Modifier.weight(1f))
                } else {
                    if (editing == null) PlusButton(options, onTap = { menu = true })
                    BasicTextField(
                        state = field,
                        inputTransformation = input,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = if (tooLong) colors.error else colors.onSurface),
                        cursorBrush = caretBrush(),
                        lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 6),
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                        modifier = Modifier.weight(1f).contentReceiver(paste).focusRequester(focus).padding(horizontal = 6.dp, vertical = 14.dp),
                        decorator = { inner ->
                            Box(contentAlignment = Alignment.CenterStart) {
                                if (text.isEmpty()) {
                                    Text(
                                        if (context.isGroup) stringResource(R.string.message_placeholder) else stringResource(R.string.dm_message_to, context.peer.handle),
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = colors.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                inner()
                            }
                        },
                    )
                }
                val showMic = if (recording != null) !locked else text.isBlank() && editing == null && attached.isEmpty()
                val trailing = when {
                    showMic -> Trailing.Mic
                    recording != null -> Trailing.SendRecording
                    else -> Trailing.Send
                }
                AnimatedContent(
                    targetState = trailing,
                    transitionSpec = {
                        (scaleIn(spring(dampingRatio = 0.55f, stiffness = 520f), initialScale = 0.5f) + fadeIn(tween(120))) togetherWith
                            (scaleOut(tween(110), targetScale = 0.5f) + fadeOut(tween(110))) using SizeTransform(clip = false)
                    },
                    label = "trailing",
                ) { shown ->
                    if (shown == Trailing.Mic) {
                        MicButton(
                            recording = recording != null,
                            drag = drag,
                            hint = holdHint,
                            onTap = {
                                haptics.performHapticFeedback(HapticFeedbackType.Reject)
                                holdHint = true
                            },
                            onStart = {
                                holdHint = false
                                startRecording()
                            },
                            onDrag = { drag = it },
                            onLock = { locked = true },
                            onCancel = ::discardRecording,
                            onRelease = ::sendRecording,
                        )
                    } else if (shown == Trailing.SendRecording) {
                        SendButton(enabled = true, editing = false, onClick = ::sendRecording)
                    } else {
                        SendButton(enabled = canSend && !thread.busy, editing = editing != null) {
                            haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                            if (editing != null) {
                                thread.sendText(text)
                            } else {
                                if (attached.isEmpty()) {
                                    thread.sendText(text)
                                } else {
                                    attached.forEachIndexed { index, file -> thread.sendFile(file, caption = if (index == 0) text else "") }
                                }
                                draft.files = emptyList()
                                draft.text = ""
                                write("")
                            }
                            lastTyping = 0
                        }
                    }
                }
            }
        }
    }
    if (menu) {
        ActionMenuSheet(
            items = options.map { ActionMenuItem(it.label, it.icon, onClick = it.onPick) },
            onDismiss = { menu = false },
            mutedIcons = true,
        )
    }
    val croppingIndex = cropping
    val croppingFile = croppingIndex?.let { attached.getOrNull(it) }
    if (croppingIndex != null && croppingFile != null) {
        ImageCropDialog(
            load = { withContext(Dispatchers.Default) { DmMedia.decode(croppingFile.bytes) } },
            onSave = { bitmap ->
                cropping = null
                scope.launch {
                    DmMedia.cropped(bitmap, croppingFile.name)?.let { done ->
                        draft.files = draft.files.mapIndexed { index, file -> if (index == croppingIndex && file === croppingFile) done else file }
                    }
                }
            },
            onDismiss = { cropping = null },
        )
    }
    if (gifs) {
        GifPickerSheet(dm.gifs, dm.baseUrl, onPick = {
            gifs = false
            thread.sendGif(it)
        }, onDismiss = { gifs = false })
    }
    if (poll) {
        PollDialog(group = context.isGroup, onCreate = {
            poll = false
            thread.sendPoll(it)
        }, onDismiss = { poll = false })
    }
}

@Composable
private fun ComposerContext(title: AnnotatedString, summary: String, onClose: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (summary.isNotBlank()) {
                Text(summary, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        IconButton(onClick = onClose, modifier = Modifier.size(36.dp)) {
            Icon(painterResource(LucideR.drawable.lucide_ic_x), stringResource(R.string.close), Modifier.size(16.dp))
        }
    }
    HorizontalDivider(Modifier.padding(horizontal = 12.dp, vertical = 2.dp), color = colors.outlineVariant.copy(alpha = 0.5f))
}

@Composable
private fun AttachmentStrip(files: List<PreparedFile>, onCrop: (Int) -> Unit, onRemove: (Int) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 10.dp, end = 10.dp, top = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        files.forEachIndexed { index, file ->
            val photo = file.mime.startsWith("image/")
            val croppable = photo && file.mime != "image/gif" && file.mime != "image/svg+xml"
            Box(Modifier.size(76.dp)) {
                Box(
                    Modifier
                        .padding(top = 6.dp, end = 6.dp)
                        .size(70.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.surfaceVariant)
                        .clickable(enabled = croppable, onClickLabel = stringResource(R.string.crop_image)) { onCrop(index) },
                    contentAlignment = Alignment.Center,
                ) {
                    if (photo) {
                        AsyncImage(model = file.bytes, contentDescription = file.name, contentScale = ContentScale.Crop, modifier = Modifier.size(70.dp))
                    } else {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(6.dp)) {
                            Icon(painterResource(LucideR.drawable.lucide_ic_file_text), null, Modifier.size(22.dp), tint = colors.onSurfaceVariant)
                            Spacer(Modifier.height(4.dp))
                            Text(file.name, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(colors.inverseSurface)
                        .clickable(role = Role.Button) { onRemove(index) }
                        .semantics { contentDescription = file.name },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(painterResource(LucideR.drawable.lucide_ic_x), stringResource(R.string.dm_attachment_remove), Modifier.size(12.dp), tint = colors.inverseOnSurface)
                }
            }
        }
    }
}

@Composable
private fun PlusButton(options: List<PlusOption>, onTap: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    var open by remember { mutableStateOf(false) }
    var hovered by remember { mutableIntStateOf(-1) }
    val bounds = remember { mutableStateMapOf<Int, Rect>() }
    var origin by remember { mutableStateOf(Offset.Zero) }
    val current by rememberUpdatedState(options)
    val tap by rememberUpdatedState(onTap)
    val label = stringResource(R.string.dm_attach)
    Box(
        Modifier
            .size(40.dp)
            .clip(CircleShape)
            .onGloballyPositioned { origin = it.positionOnScreen() }
            .semantics {
                role = Role.Button
                onClick(label) {
                    tap()
                    true
                }
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    var released = false
                    val up = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                        waitForUpOrCancellation().also { released = true }
                    }
                    if (released) {
                        if (up != null) tap()
                        return@awaitEachGesture
                    }
                    bounds.clear()
                    hovered = -1
                    open = true
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    var picked = -1
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        change.consume()
                        val at = origin + change.position
                        val over = bounds.entries.firstOrNull { it.value.contains(at) }?.key ?: -1
                        if (over != hovered) {
                            hovered = over
                            if (over >= 0) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                        }
                        if (!change.pressed) {
                            picked = over
                            break
                        }
                    }
                    open = false
                    hovered = -1
                    if (picked >= 0) current.getOrNull(picked)?.onPick?.invoke()
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(LucideR.drawable.lucide_ic_plus), null, Modifier.size(22.dp), tint = colors.onSurfaceVariant)
        if (open) {
            Popup(alignment = Alignment.BottomStart, offset = IntOffset(-with(density) { 6.dp.roundToPx() }, -with(density) { 52.dp.roundToPx() })) {
                val shown = remember { MutableTransitionState(false).apply { targetState = true } }
                AnimatedVisibility(
                    visibleState = shown,
                    enter = fadeIn(tween(120)) + scaleIn(tween(160), initialScale = 0.85f, transformOrigin = TransformOrigin(0f, 1f)),
                ) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = colors.surfaceContainerHighest,
                        shadowElevation = 12.dp,
                    ) {
                        Column(Modifier.width(IntrinsicSize.Max).widthIn(min = 220.dp).padding(vertical = 6.dp)) {
                            options.forEachIndexed { index, option ->
                                val active = hovered == index
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .background(if (active) colors.onSurface.copy(alpha = 0.08f) else Color.Transparent)
                                        .onGloballyPositioned { bounds[index] = Rect(it.positionOnScreen(), it.size.toSize()) }
                                        .padding(horizontal = 18.dp, vertical = 13.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Icon(painterResource(option.icon), null, Modifier.size(20.dp), tint = colors.onSurfaceVariant)
                                    Text(
                                        option.label,
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight = FontWeight.Medium,
                                        color = colors.onSurface,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MicButton(
    recording: Boolean,
    drag: Offset,
    hint: Boolean,
    onTap: () -> Unit,
    onStart: () -> Boolean,
    onDrag: (Offset) -> Unit,
    onLock: () -> Unit,
    onCancel: () -> Unit,
    onRelease: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val lockPx = with(density) { LockDistance.toPx() }
    val cancelPx = with(density) { CancelDistance.toPx() }
    val tap by rememberUpdatedState(onTap)
    val start by rememberUpdatedState(onStart)
    val move by rememberUpdatedState(onDrag)
    val lock by rememberUpdatedState(onLock)
    val cancel by rememberUpdatedState(onCancel)
    val release by rememberUpdatedState(onRelease)
    val scale by animateFloatAsState(if (recording) 1.3f else 1f, label = "mic")
    val label = stringResource(R.string.dm_record_voice)
    Box(contentAlignment = Alignment.Center) {
        if (recording) {
            val progress = (-drag.y / lockPx).coerceIn(0f, 1f)
            Popup(alignment = Alignment.BottomCenter, offset = IntOffset(0, -with(density) { (64.dp + 24.dp * progress).roundToPx() })) {
                Surface(shape = CircleShape, color = colors.surfaceContainerHighest, border = BorderStroke(1.dp, colors.outlineVariant), shadowElevation = 4.dp) {
                    Column(Modifier.padding(horizontal = 10.dp, vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            painterResource(if (progress >= 1f) LucideR.drawable.lucide_ic_lock else LucideR.drawable.lucide_ic_lock_open),
                            stringResource(R.string.dm_recording_lock),
                            Modifier.size(18.dp),
                        )
                        Spacer(Modifier.height(6.dp))
                        Icon(painterResource(LucideR.drawable.lucide_ic_chevron_up), null, Modifier.size(16.dp).graphicsLayer { alpha = 1f - progress }, tint = colors.onSurfaceVariant)
                    }
                }
            }
        }
        if (hint && !recording) {
            Popup(alignment = Alignment.BottomEnd, offset = IntOffset(0, -with(density) { 48.dp.roundToPx() })) {
                Surface(shape = RoundedCornerShape(10.dp), color = colors.inverseSurface, shadowElevation = 4.dp) {
                    Text(
                        stringResource(R.string.dm_hold_to_record),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.inverseOnSurface,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }
        }
        Box(
            Modifier
                .size(40.dp)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
                .clip(CircleShape)
                .background(if (recording) colors.error else Color.Transparent)
                .semantics {
                    role = Role.Button
                    contentDescription = label
                    onClick(label) {
                        tap()
                        true
                    }
                }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        var released = false
                        val up = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                            waitForUpOrCancellation().also { released = true }
                        }
                        if (released) {
                            if (up != null) tap()
                            return@awaitEachGesture
                        }
                        if (!start()) return@awaitEachGesture
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        var outcome = Outcome.Cancel
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            change.consume()
                            if (!change.pressed) {
                                outcome = Outcome.Send
                                break
                            }
                            val moved = change.position - down.position
                            move(Offset(moved.x.coerceAtMost(0f), moved.y.coerceAtMost(0f)))
                            if (-moved.y > lockPx) {
                                outcome = Outcome.Lock
                                break
                            }
                            if (-moved.x > cancelPx) {
                                outcome = Outcome.Cancel
                                break
                            }
                        }
                        move(Offset.Zero)
                        when (outcome) {
                            Outcome.Lock -> {
                                haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
                                lock()
                            }
                            Outcome.Cancel -> {
                                haptics.performHapticFeedback(HapticFeedbackType.Reject)
                                cancel()
                            }
                            Outcome.Send -> release()
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(LucideR.drawable.lucide_ic_mic),
                null,
                Modifier.size(20.dp),
                tint = if (recording) colors.onError else colors.onSurfaceVariant,
            )
        }
    }
}

private enum class Outcome { Send, Lock, Cancel }

private val LockDistance = 80.dp
private val CancelDistance = 110.dp

@Composable
private fun RecordingContent(recorder: VoiceRecorder, locked: Boolean, drag: Offset, onDiscard: () -> Unit, onLimit: () -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val bars = remember(recorder) { mutableStateListOf<Double>().apply { repeat(BARS) { add(0.0) } } }
    var seconds by remember(recorder) { mutableIntStateOf(0) }
    val limit by rememberUpdatedState(onLimit)
    LaunchedEffect(recorder) {
        while (true) {
            delay(100)
            bars.removeAt(0)
            bars.add(recorder.sample())
            seconds = recorder.elapsedSeconds
            if (seconds >= recorder.maxSeconds) {
                limit()
                break
            }
        }
    }
    val pulse by rememberInfiniteTransition(label = "recording").animateFloat(1f, 0.25f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "dot")
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        if (locked) {
            IconButton(onClick = onDiscard) {
                Icon(painterResource(LucideR.drawable.lucide_ic_trash_2), stringResource(R.string.dm_discard_recording), tint = colors.error)
            }
        } else {
            Spacer(Modifier.width(14.dp))
        }
        Box(Modifier.size(10.dp).graphicsLayer { alpha = pulse }.clip(CircleShape).background(colors.error))
        Spacer(Modifier.width(8.dp))
        Text(clock(seconds), style = MaterialTheme.typography.labelLarge)
        Spacer(Modifier.width(12.dp))
        if (locked) {
            Waveform(bars.toList(), 1f, colors.primary, Modifier.weight(1f).height(24.dp).padding(end = 8.dp))
        } else {
            val cancelPx = with(density) { CancelDistance.toPx() }
            val slide = (-drag.x / cancelPx).coerceIn(0f, 1f)
            Row(
                Modifier
                    .weight(1f)
                    .graphicsLayer {
                        translationX = drag.x * 0.5f
                        alpha = 1f - slide
                    },
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(painterResource(LucideR.drawable.lucide_ic_chevron_left), null, Modifier.size(16.dp), tint = colors.onSurfaceVariant)
                Text(stringResource(R.string.dm_slide_to_cancel), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant, maxLines = 1)
            }
        }
    }
}

@Composable
private fun SendButton(enabled: Boolean, editing: Boolean, onClick: () -> Unit) {
    val scope = rememberCoroutineScope()
    val bounce = remember { Animatable(1f) }
    FilledIconButton(
        onClick = {
            scope.launch {
                bounce.snapTo(0.8f)
                bounce.animateTo(1f, spring(dampingRatio = 0.4f, stiffness = 700f))
            }
            onClick()
        },
        enabled = enabled,
        shape = CircleShape,
        modifier = Modifier
            .padding(start = 2.dp)
            .size(38.dp)
            .graphicsLayer {
                scaleX = bounce.value
                scaleY = bounce.value
            },
    ) {
        Icon(
            painterResource(if (editing) LucideR.drawable.lucide_ic_check else LucideR.drawable.lucide_ic_arrow_up),
            stringResource(if (editing) R.string.dm_save_edit else R.string.send),
            Modifier.size(20.dp),
        )
    }
}

private enum class Trailing { Mic, SendRecording, Send }
