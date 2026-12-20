package cc.ysocial.android.post.composer

import cc.ysocial.android.ui.components.QuoteMarquee
import androidx.compose.material3.ExperimentalMaterial3Api
import cc.ysocial.android.ui.components.Sheet
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.SheetValue
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import cc.ysocial.android.ui.components.caretBrush
import cc.ysocial.android.ui.components.ActionMenuSheet
import cc.ysocial.android.ui.components.ActionMenuItem
import cc.ysocial.android.ui.theme.Corners
import android.Manifest
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import cc.ysocial.android.ui.components.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import cc.ysocial.android.ui.components.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import cc.ysocial.android.R
import cc.ysocial.android.dm.GifSearchSheet
import cc.ysocial.android.dm.RecordingBar
import cc.ysocial.android.post.LocalPostMedia
import cc.ysocial.android.post.SongCard
import cc.ysocial.shared.api.PostImagesApi
import cc.ysocial.shared.composer.ComposerInspiration
import cc.ysocial.shared.network.ApiError
import cc.ysocial.shared.network.MediaUrl
import coil3.compose.AsyncImage
import com.composables.icons.lucide.R as LucideR

/**
 * The post composer, full screen: text with `#topic` and `@mention` suggestions, up to four
 * images, a GIF, a song, a voice message or audio file, a poll, and drafts, like the web composer.
 * With [PostComposerController.quote] it writes a quote of that post; with
 * [PostComposerController.replyTo] a reply, shown under the post it answers.
 *
 * [onDismiss] closes it; the controller keeps what's in it. Closing a composer with unsaved work
 * asks to save it as a draft or discard it first, when drafts are on. [onPublish] gets the post to
 * send; the caller closes the composer then. [postError] is why the last post failed.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PostComposerDialog(
    controller: PostComposerController,
    avatarUrl: String?,
    /** The viewer's id, left out when inviting people to a voice chat. */
    viewerId: String? = null,
    postError: ApiError?,
    onClearPostError: () -> Unit,
    onDismiss: () -> Unit,
    onPublish: (OutgoingPost) -> Unit,
) {
    val quote = controller.quote
    val replyTo = controller.replyTo
    var leaving by rememberSaveable { mutableStateOf(false) }
    var attachMenu by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        focus.requestFocus()
        controller.loadDrafts()
        controller.loadVoiceChats()
    }
    val tools = rememberComposerTools(controller)

    fun close() {
        if (controller.draftsEnabled && controller.dirty) leaving = true else onDismiss()
    }

    val haptics = LocalHapticFeedback.current
    fun publish() {
        controller.takeOutgoing()?.let {
            haptics.performHapticFeedback(HapticFeedbackType.Confirm)
            onPublish(it)
        }
    }

    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { value ->
            val blocked = value == SheetValue.Hidden && controller.draftsEnabled && controller.dirty
            if (blocked) leaving = true
            !blocked
        },
    )
    Sheet(onDismiss = ::close, state = sheetState) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
            ) {
                Text(
                    stringResource(
                        when {
                            quote != null -> R.string.composer_quote_title
                            replyTo != null -> R.string.composer_write_reply
                            else -> R.string.composer_write_post
                        },
                    ),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = ::close, modifier = Modifier.offset(x = 12.dp)) {
                    Icon(painterResource(LucideR.drawable.lucide_ic_x), stringResource(R.string.composer_close), Modifier.size(20.dp))
                }
            }
            replyTo?.let {
                ComposerReplyContext(it)
                Spacer(Modifier.height(12.dp))
            }
            val voiceChat = controller.voiceChat
            if (voiceChat != null) {
                Column(
                    Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    VoiceChatFields(
                        controller = controller,
                        chat = voiceChat,
                        viewerId = viewerId,
                        onTitleChange = { if (postError != null) onClearPostError() },
                        onOpen = ::publish,
                    )
                    postError?.let { MessageText(composerMessage(it)) }
                }
                return@Column
            }
            Column(
                Modifier
                    .weight(1f, fill = false)
                    .fillMaxWidth()
                    .clip(ComposerCardShape)
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(start = 8.dp, end = 8.dp, top = 6.dp, bottom = 8.dp),
            ) {
                Column(
                    Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    ComposerTextField(
                        controller = controller,
                        enabled = controller.voice !is ComposerVoice.Recording,
                        placeholder = when {
                            quote != null -> stringResource(R.string.composer_quote_placeholder)
                            replyTo != null -> stringResource(R.string.reply_to, replyTo.author.handle)
                            else -> null
                        },
                        onChange = { if (postError != null) onClearPostError() },
                        focus = focus,
                        modifier = Modifier.heightIn(min = 44.dp),
                    )
                    ComposerAttachments(controller)
                    quote?.let { ComposerQuotePreview(it) }
                }
                Spacer(Modifier.height(6.dp))
                val recording = controller.voice as? ComposerVoice.Recording
                if (recording != null) {
                    RecordingBar(
                        recorder = recording.recorder,
                        onCancel = controller::cancelRecording,
                        onSend = controller::finishRecording,
                    )
                } else {
                    ComposerToolbar(
                        controller = controller,
                        attachMenu = attachMenu,
                        onAttachMenu = { attachMenu = it },
                        onPickImages = tools.pickImages,
                        onPickAudio = tools.pickAudio,
                        onGif = { tools.gifPicker = true },
                        onSong = { tools.songPicker = true },
                        onRecord = tools.record,
                        onDrafts = { tools.draftsOpen = true },
                        onPublish = ::publish,
                    )
                }
            }
            if (controller.mentionSuggestions.isNotEmpty()) {
                MentionSuggestions(controller.mentionSuggestions, controller::pickMention)
            } else if (controller.topicSuggestions.isNotEmpty()) {
                TopicSuggestions(controller.topicSuggestions, controller::pickTopic)
            }
            postError?.let {
                Spacer(Modifier.height(8.dp))
                MessageText(composerMessage(it))
            }
        }
        ComposerToolSheets(controller, tools)
        if (leaving) {
            LeaveDialog(
                controller = controller,
                onStay = { leaving = false },
                onSave = {
                    controller.saveDraft {
                        leaving = false
                        onDismiss()
                    }
                },
                onDiscard = {
                    controller.discard()
                    leaving = false
                    onDismiss()
                },
            )
        }
    }
}

/** The text field, one line high and growing with each new one; an inspiring quote stands in for the placeholder. */
@Composable
internal fun ComposerTextField(
    controller: PostComposerController,
    enabled: Boolean,
    placeholder: String?,
    onChange: () -> Unit,
    focus: FocusRequester,
    modifier: Modifier = Modifier,
) {
    val style = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface, lineHeight = 24.sp)
    Box(modifier.padding(top = 10.dp).animateContentSize()) {
        if (controller.text.text.isEmpty()) {
            QuoteMarquee(
                placeholder ?: ComposerInspiration.label(controller.inspiration),
                style = style,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        BasicTextField(
            value = controller.text,
            onValueChange = {
                controller.onTextChange(it)
                onChange()
            },
            enabled = enabled,
            textStyle = style,
            cursorBrush = caretBrush(),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            modifier = Modifier.fillMaxWidth().focusRequester(focus),
        )
    }
}

/** What's attached: GIF, song, images, poll and voice message, each with a way to remove it. */
@Composable
internal fun ComposerAttachments(controller: PostComposerController, media: Boolean = true, extras: Boolean = true) {
    if (media) ComposerMedia(controller)
    if (extras) ComposerExtras(controller)
}

@Composable
private fun ComposerMedia(controller: PostComposerController) {
    controller.gif?.let { gif ->
        Box {
            AsyncImage(
                model = MediaUrl.gif(controller.baseUrl, gif.previewUrl) ?: MediaUrl.gif(controller.baseUrl, gif.url),
                contentDescription = gif.title,
                contentScale = ContentScale.Fit,
                modifier = Modifier.heightIn(max = 160.dp).clip(Corners.xl),
            )
            RemoveButton(stringResource(R.string.composer_remove_gif), Modifier.align(Alignment.TopEnd).padding(4.dp), controller::removeGif)
        }
    }
    controller.song?.let { song ->
        // A preview of the song stops once it's removed, swapped or the composer closes.
        val media = LocalPostMedia.current
        DisposableEffect(song.id, media) {
            onDispose {
                media?.let { if (it.audio.current == it.songPreview(song.id)) it.audio.stop() }
            }
        }
        Box {
            SongCard(song, Modifier.padding(top = 6.dp, end = 6.dp))
            RemoveButton(stringResource(R.string.composer_remove_song), Modifier.align(Alignment.TopEnd), controller::removeSong)
        }
    }
    if (controller.images.isNotEmpty()) ComposerImages(controller.images, controller::removeImage, controller::crop)
    controller.imageError?.let { MessageText(it) }
}

@Composable
private fun ComposerExtras(controller: PostComposerController) {
    controller.poll?.let { poll ->
        PollFields(poll, controller::updatePoll, controller::removePoll, enabled = true)
    }
    when (val voice = controller.voice) {
        is ComposerVoice.Processing -> Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(10.dp))
            Text(
                when {
                    voice.name == null -> stringResource(R.string.composer_processing_voice)
                    voice.name.isEmpty() -> stringResource(R.string.composer_processing_audio_file)
                    else -> stringResource(R.string.composer_processing_audio, voice.name)
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = controller::removeVoice) {
                Icon(painterResource(LucideR.drawable.lucide_ic_x), stringResource(R.string.composer_remove_voice), Modifier.size(16.dp))
            }
        }
        is ComposerVoice.Ready -> Box {
            ComposerVoicePreview(voice.draft, voice.local, Modifier.padding(top = 6.dp, end = 6.dp))
            RemoveButton(stringResource(R.string.composer_remove_voice), Modifier.align(Alignment.TopEnd), controller::removeVoice)
        }
        else -> Unit
    }
    controller.voiceError?.let { MessageText(it) }
}

private val ComposerCardShape = RoundedCornerShape(28.dp)
private val ToolSize = Modifier.size(40.dp)

@Composable
private fun ComposerToolbar(
    controller: PostComposerController,
    attachMenu: Boolean,
    onAttachMenu: (Boolean) -> Unit,
    onPickImages: () -> Unit,
    onPickAudio: () -> Unit,
    onGif: () -> Unit,
    onSong: () -> Unit,
    onRecord: () -> Unit,
    onDrafts: () -> Unit,
    onPublish: () -> Unit,
) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val voiceIdle = controller.voice == ComposerVoice.Idle
    var moreMenu by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        IconButton(
            onClick = { onAttachMenu(true) },
            enabled = !controller.imagesBusy && !(controller.imagesFull && !voiceIdle),
            modifier = ToolSize,
        ) {
            Icon(painterResource(LucideR.drawable.lucide_ic_plus), stringResource(R.string.composer_attach), tint = muted, modifier = Modifier.size(20.dp))
        }
        val gifLabel = stringResource(if (controller.gif != null) R.string.composer_change_gif else R.string.composer_add_gif)
        IconButton(onClick = onGif, modifier = ToolSize) {
            Text(
                "GIF",
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                fontWeight = FontWeight.Bold,
                color = muted,
                modifier = Modifier.semantics { contentDescription = gifLabel },
            )
        }
        if (voiceIdle) {
            IconButton(onClick = onRecord, modifier = ToolSize) {
                Icon(painterResource(LucideR.drawable.lucide_ic_mic), stringResource(R.string.composer_record), tint = muted, modifier = Modifier.size(20.dp))
            }
        }
        IconButton(onClick = { moreMenu = true }, modifier = ToolSize) {
            Icon(painterResource(LucideR.drawable.lucide_ic_ellipsis), stringResource(R.string.menu_more), tint = muted, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.weight(1f))
        LimitRing(controller.length)
        if (controller.draftsEnabled) {
            val voice = (controller.voice as? ComposerVoice.Ready)?.draft
            IconButton(onClick = { controller.saveDraft() }, enabled = controller.canSaveDraft && !controller.savingDraft, modifier = ToolSize) {
                Icon(
                    painterResource(LucideR.drawable.lucide_ic_save),
                    stringResource(
                        when {
                            voice == null -> R.string.composer_save_draft
                            voice.isAudioFile -> R.string.composer_audio_not_draftable
                            else -> R.string.composer_voice_not_draftable
                        },
                    ),
                    tint = muted,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        FilledIconButton(
            onClick = onPublish,
            enabled = controller.canPublish,
            shape = CircleShape,
            modifier = Modifier.size(40.dp),
        ) {
            Icon(
                painterResource(LucideR.drawable.lucide_ic_arrow_up),
                stringResource(
                    when {
                        controller.quote != null -> R.string.composer_publish_quote
                        controller.replyTo != null -> R.string.composer_publish_reply
                        else -> R.string.composer_publish
                    },
                ),
                modifier = Modifier.size(20.dp),
            )
        }
    }
    if (attachMenu) {
        ActionMenuSheet(
            items = listOf(
                ActionMenuItem(stringResource(R.string.composer_attach_images), LucideR.drawable.lucide_ic_image, enabled = !controller.imagesFull && !controller.imagesBusy, onClick = onPickImages),
                ActionMenuItem(stringResource(R.string.composer_attach_audio), LucideR.drawable.lucide_ic_music, enabled = voiceIdle, onClick = onPickAudio),
            ),
            onDismiss = { onAttachMenu(false) },
        )
    }
    if (moreMenu) {
        val drafts = controller.drafts.size
        ActionMenuSheet(
            items = buildList {
                add(ActionMenuItem(stringResource(if (controller.song != null) R.string.composer_change_song else R.string.composer_add_song), LucideR.drawable.lucide_ic_disc_3, onClick = onSong))
                if (controller.poll == null) {
                    add(ActionMenuItem(stringResource(R.string.composer_add_poll), LucideR.drawable.lucide_ic_chart_no_axes_column, onClick = controller::addPoll))
                }
                if (controller.quote == null && controller.voiceChatsAvailable) {
                    add(ActionMenuItem(stringResource(R.string.voice_chat_start), LucideR.drawable.lucide_ic_audio_lines, enabled = controller.canStartVoiceChat, onClick = controller::startVoiceChat))
                }
                if (controller.draftsEnabled && drafts > 0) {
                    add(ActionMenuItem(stringResource(R.string.composer_drafts_count, drafts), LucideR.drawable.lucide_ic_notepad_text, enabled = !controller.savingDraft, onClick = onDrafts))
                }
            },
            onDismiss = { moreMenu = false },
        )
    }
}

@Composable
private fun LeaveDialog(controller: PostComposerController, onStay: () -> Unit, onSave: () -> Unit, onDiscard: () -> Unit) {
    val voice = (controller.voice as? ComposerVoice.Ready)?.draft
    val saving = controller.savingDraft
    AlertDialog(
        onDismissRequest = { if (!saving) onStay() },
        title = { Text(stringResource(R.string.composer_leave_title)) },
        text = {
            Text(
                stringResource(
                    when {
                        controller.voiceChat != null -> R.string.voice_chat_leave_body
                        controller.canSaveDraft || voice == null -> R.string.composer_leave_body
                        voice.isAudioFile -> R.string.composer_leave_body_audio
                        else -> R.string.composer_leave_body_voice
                    },
                ),
            )
        },
        confirmButton = {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = onStay, enabled = !saving, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.composer_keep_writing)) }
                TextButton(onClick = onSave, enabled = controller.canSaveDraft && !saving, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.composer_save_as_draft))
                }
                TextButton(onClick = onDiscard, enabled = !saving, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.composer_discard), color = MaterialTheme.colorScheme.error)
                }
            }
        },
    )
}
