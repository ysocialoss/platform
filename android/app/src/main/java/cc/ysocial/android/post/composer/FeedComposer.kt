package cc.ysocial.android.post.composer

import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cc.ysocial.android.R
import cc.ysocial.android.dm.RecordingBar
import cc.ysocial.android.ui.components.ActionMenuItem
import cc.ysocial.android.ui.components.ActionMenuSheet
import cc.ysocial.shared.network.ApiError
import com.composables.icons.lucide.R as LucideR

private val FeedComposerShape = RoundedCornerShape(28.dp)
private val ToolButton = 36.dp

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FeedComposer(
    controller: PostComposerController,
    viewerId: String?,
    postError: ApiError?,
    onClearPostError: () -> Unit,
    onPublish: (OutgoingPost) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    requestFocus: Boolean = false,
    onFocusRequested: () -> Unit = {},
) {
    val tools = rememberComposerTools(controller)
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    var focused by remember { mutableStateOf(false) }
    var attachMenu by remember { mutableStateOf(false) }
    var moreMenu by remember { mutableStateOf(false) }
    LaunchedEffect(controller) {
        controller.loadDrafts()
        controller.loadVoiceChats()
    }
    LaunchedEffect(requestFocus) {
        if (requestFocus) {
            focus.requestFocus()
            onFocusRequested()
        }
    }
    val keyboard = WindowInsets.isImeVisible
    var keyboardShown by remember { mutableStateOf(false) }
    LaunchedEffect(keyboard) {
        if (!keyboard && keyboardShown && focused) focusManager.clearFocus()
        keyboardShown = keyboard
    }

    val haptics = LocalHapticFeedback.current
    fun publish() {
        controller.takeOutgoing()?.let {
            haptics.performHapticFeedback(HapticFeedbackType.Confirm)
            focusManager.clearFocus()
            onPublish(it)
        }
    }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(FeedComposerShape)
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .border(1.dp, if (focused) MaterialTheme.colorScheme.outlineVariant else Color.Transparent, FeedComposerShape)
                .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp)
                .animateContentSize(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val voiceChat = controller.voiceChat
            if (voiceChat != null) {
                VoiceChatFields(
                    controller = controller,
                    chat = voiceChat,
                    viewerId = viewerId,
                    onTitleChange = { if (postError != null) onClearPostError() },
                    onOpen = ::publish,
                )
                return@Column
            }
            Column(Modifier.padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ComposerAttachments(controller, media = true, extras = false)
            }
            ComposerTextField(
                controller = controller,
                enabled = controller.voice !is ComposerVoice.Recording,
                placeholder = placeholder,
                onChange = { if (postError != null) onClearPostError() },
                focus = focus,
                modifier = Modifier
                    .padding(end = 8.dp)
                    .heightIn(min = 36.dp)
                    .onFocusChanged { focused = it.isFocused },
            )
            Column(Modifier.padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ComposerAttachments(controller, media = false, extras = true)
            }
            val recording = controller.voice as? ComposerVoice.Recording
            if (recording != null) {
                RecordingBar(
                    recorder = recording.recorder,
                    onCancel = controller::cancelRecording,
                    onSend = controller::finishRecording,
                )
            } else {
                FeedComposerToolbar(
                    controller = controller,
                    tools = tools,
                    attachMenu = attachMenu,
                    onAttachMenu = { attachMenu = it },
                    moreMenu = moreMenu,
                    onMoreMenu = { moreMenu = it },
                    onPublish = ::publish,
                )
            }
        }
        if (controller.mentionSuggestions.isNotEmpty()) {
            MentionSuggestions(controller.mentionSuggestions, controller::pickMention)
        } else if (controller.topicSuggestions.isNotEmpty()) {
            TopicSuggestions(controller.topicSuggestions, controller::pickTopic)
        }
        postError?.let { MessageText(composerMessage(it), Modifier.padding(horizontal = 16.dp)) }
    }
    ComposerToolSheets(controller, tools)
}

@Composable
private fun FeedComposerToolbar(
    controller: PostComposerController,
    tools: ComposerTools,
    attachMenu: Boolean,
    onAttachMenu: (Boolean) -> Unit,
    moreMenu: Boolean,
    onMoreMenu: (Boolean) -> Unit,
    onPublish: () -> Unit,
) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val voiceIdle = controller.voice == ComposerVoice.Idle
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        modifier = Modifier.fillMaxWidth().offset(x = (-8).dp),
    ) {
        ToolIcon(
            LucideR.drawable.lucide_ic_plus,
            stringResource(R.string.composer_attach),
            enabled = !controller.imagesBusy && !(controller.imagesFull && !voiceIdle),
        ) { onAttachMenu(true) }
        val gifLabel = stringResource(if (controller.gif != null) R.string.composer_change_gif else R.string.composer_add_gif)
        IconButton(onClick = { tools.gifPicker = true }, modifier = Modifier.size(ToolButton)) {
            Text(
                "GIF",
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                color = muted,
                modifier = Modifier.semantics { contentDescription = gifLabel },
            )
        }
        if (voiceIdle) ToolIcon(LucideR.drawable.lucide_ic_mic, stringResource(R.string.composer_record), onClick = tools.record)
        ToolIcon(LucideR.drawable.lucide_ic_ellipsis, stringResource(R.string.menu_more)) { onMoreMenu(true) }
        Spacer(Modifier.weight(1f))
        LimitRing(controller.length)
        if (controller.draftsEnabled) {
            val voice = (controller.voice as? ComposerVoice.Ready)?.draft
            ToolIcon(
                LucideR.drawable.lucide_ic_save,
                stringResource(
                    when {
                        voice == null -> R.string.composer_save_draft
                        voice.isAudioFile -> R.string.composer_audio_not_draftable
                        else -> R.string.composer_voice_not_draftable
                    },
                ),
                enabled = controller.canSaveDraft && !controller.savingDraft,
            ) { controller.saveDraft() }
        }
        IconButton(
            onClick = onPublish,
            enabled = controller.canPublish,
            colors = IconButtonDefaults.iconButtonColors(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                disabledContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.5f),
                disabledContentColor = MaterialTheme.colorScheme.onPrimary,
            ),
            shape = CircleShape,
            modifier = Modifier.offset(x = 8.dp).size(ToolButton),
        ) {
            Icon(painterResource(LucideR.drawable.lucide_ic_arrow_up), stringResource(R.string.composer_publish), Modifier.size(18.dp))
        }
    }
    if (attachMenu) {
        ActionMenuSheet(
            items = listOf(
                ActionMenuItem(stringResource(R.string.composer_attach_images), LucideR.drawable.lucide_ic_image, enabled = !controller.imagesFull && !controller.imagesBusy, onClick = tools.pickImages),
                ActionMenuItem(stringResource(R.string.composer_attach_audio), LucideR.drawable.lucide_ic_music, enabled = voiceIdle, onClick = tools.pickAudio),
            ),
            onDismiss = { onAttachMenu(false) },
        )
    }
    if (moreMenu) {
        ActionMenuSheet(
            items = buildList {
                add(
                    ActionMenuItem(
                        stringResource(if (controller.song != null) R.string.composer_change_song else R.string.composer_add_song),
                        LucideR.drawable.lucide_ic_disc_3,
                    ) { tools.songPicker = true },
                )
                if (controller.poll == null) {
                    add(ActionMenuItem(stringResource(R.string.composer_add_poll), LucideR.drawable.lucide_ic_chart_no_axes_column, onClick = controller::addPoll))
                }
                if (controller.voiceChatsAvailable) {
                    add(ActionMenuItem(stringResource(R.string.voice_chat_start), LucideR.drawable.lucide_ic_audio_lines, enabled = controller.canStartVoiceChat, onClick = controller::startVoiceChat))
                }
                if (controller.draftsEnabled && controller.drafts.isNotEmpty()) {
                    add(ActionMenuItem(stringResource(R.string.composer_drafts), LucideR.drawable.lucide_ic_notepad_text, enabled = !controller.savingDraft) { tools.draftsOpen = true })
                }
            },
            onDismiss = { onMoreMenu(false) },
            mutedIcons = true,
        )
    }
}

@Composable
private fun ToolIcon(icon: Int, label: String, enabled: Boolean = true, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(ToolButton)) {
        Icon(painterResource(icon), label, tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (enabled) 1f else 0.4f), modifier = Modifier.size(16.dp))
    }
}
