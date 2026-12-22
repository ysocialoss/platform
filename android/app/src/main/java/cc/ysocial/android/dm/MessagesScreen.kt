package cc.ysocial.android.dm

import cc.ysocial.android.navigation.LocalMessagesTop
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.lazy.rememberLazyListState
import java.time.format.FormatStyle
import java.time.format.DateTimeFormatter
import java.time.ZoneId
import java.time.LocalDate
import java.time.Instant
import cc.ysocial.shared.dm.DmSession
import androidx.compose.foundation.layout.width
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import cc.ysocial.android.ui.components.Bone
import cc.ysocial.android.ui.components.Skeleton
import cc.ysocial.android.ui.components.JellyCount
import cc.ysocial.android.ui.components.JellyRadio
import androidx.annotation.DrawableRes
import cc.ysocial.android.ui.theme.Corners
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import cc.ysocial.android.ui.components.AlertDialog
import cc.ysocial.android.ui.components.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import cc.ysocial.android.ui.components.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import cc.ysocial.android.ui.components.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import cc.ysocial.android.R
import cc.ysocial.android.navigation.LocalFloatingNavPadding
import cc.ysocial.android.post.timeAgo
import cc.ysocial.android.ui.components.GroupAvatar
import cc.ysocial.shared.dm.ApprovalRequest
import cc.ysocial.shared.dm.Conversation
import cc.ysocial.shared.dm.DeviceState
import cc.ysocial.shared.dm.DmCrypto
import cc.ysocial.shared.dm.InviteStatus
import com.composables.icons.lucide.R as LucideR
import cc.ysocial.android.ui.components.PaintedName
import cc.ysocial.android.presence.StatusAvatar
import androidx.annotation.StringRes
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import cc.ysocial.android.post.LocalOpenProfile
import cc.ysocial.android.post.menu.MenuRow
import kotlinx.coroutines.launch
import androidx.compose.ui.res.pluralStringResource
import android.content.Context
import androidx.compose.ui.platform.LocalContext

@Composable
private fun HeaderAction(@DrawableRes icon: Int, label: String, muted: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(40.dp)) {
        Icon(
            painterResource(icon),
            label,
            Modifier.size(16.dp),
            tint = if (muted) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
        )
    }
}

/** Why the Messages tab can't show conversations, if it can't. */
enum class MessagesAccess { SignedOut, Waitlisted, Allowed }

/** The Messages tab: setting up this phone's keys, then the conversation list. */
@Composable
fun MessagesScreen(
    controller: DmController,
    access: MessagesAccess,
    onSignIn: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var composing by rememberSaveable { mutableStateOf(false) }
    val ready = controller.ready
    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 10.dp, top = 16.dp, bottom = 12.dp).heightIn(min = 40.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.messages_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            if (access == MessagesAccess.Allowed && ready != null) {
                HeaderAction(LucideR.drawable.lucide_ic_settings, stringResource(R.string.dm_settings_title), muted = true, onClick = controller::openSettings)
                if (controller.canReadAll) {
                    HeaderAction(
                        LucideR.drawable.lucide_ic_check_check,
                        stringResource(R.string.dm_read_all),
                        muted = true,
                        enabled = !controller.busy,
                        onClick = controller::readAll,
                    )
                }
                HeaderAction(LucideR.drawable.lucide_ic_plus, stringResource(R.string.new_message), onClick = { composing = true })
            }
        }
        when {
            access == MessagesAccess.SignedOut -> Notice(
                icon = LucideR.drawable.lucide_ic_lock,
                body = stringResource(R.string.messages_signed_out),
            ) {
                Button(onClick = onSignIn, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.sign_in)) }
            }
            access == MessagesAccess.Waitlisted -> Notice(
                icon = LucideR.drawable.lucide_ic_lock,
                body = stringResource(R.string.messages_waitlist),
            )
            else -> when (val state = controller.state) {
                DmState.Off, DmState.Loading -> InboxSkeleton()
                is DmState.Failed -> Notice(icon = LucideR.drawable.lucide_ic_circle_alert, body = state.message) {
                    OutlinedButton(onClick = { controller.refresh() }) { Text(stringResource(R.string.retry)) }
                }
                is DmState.Device -> DeviceContent(controller, state.device, onCompose = { composing = true })
            }
        }
    }
    if (composing && ready != null) {
        NewChatSheet(
            api = controller.suggestions,
            selfId = ready.device.userId,
            busy = controller.busy,
            error = controller.actionError,
            onStart = { handles, name ->
                if (handles.size == 1) controller.startConversation(handles.single()) { composing = false }
                else controller.startGroup(handles, name) { composing = false }
            },
            onDismiss = {
                composing = false
                controller.clearActionError()
            },
        )
    }
}

@Composable
private fun DeviceContent(controller: DmController, device: DeviceState, onCompose: () -> Unit) {
    when (device) {
        is DeviceState.Pending -> Notice(
            icon = LucideR.drawable.lucide_ic_key_round,
            title = stringResource(R.string.messages_pending_title),
            body = stringResource(R.string.messages_pending_body),
            code = DmCrypto.formatCode(device.requestCode),
            error = controller.actionError,
        ) {
            OutlinedButton(onClick = { controller.refresh(quiet = true) }) { Text(stringResource(R.string.check_again)) }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            RecoveryRestoreButton(controller)
            ResetIdentitySection(controller)
        }
        is DeviceState.Confirm -> Notice(
            icon = LucideR.drawable.lucide_ic_shield_check,
            title = stringResource(R.string.messages_confirm_title),
            body = stringResource(R.string.messages_confirm_body),
            code = device.code,
            error = controller.actionError,
        ) {
            Button(onClick = controller::confirmIdentity, enabled = !controller.busy, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.messages_codes_match))
            }
        }
        is DeviceState.Revoked -> Notice(
            icon = LucideR.drawable.lucide_ic_shield_alert,
            title = stringResource(R.string.messages_revoked_title),
            body = stringResource(R.string.messages_revoked_body),
            error = controller.actionError,
        ) {
            Button(onClick = controller::setUpAgain, enabled = !controller.busy) { Text(stringResource(R.string.messages_set_up_again)) }
        }
        is DeviceState.DeviceLimit -> Notice(
            icon = LucideR.drawable.lucide_ic_shield_alert,
            body = stringResource(R.string.messages_device_limit),
            error = controller.actionError,
        ) {
            OutlinedButton(onClick = { controller.refresh() }) { Text(stringResource(R.string.retry)) }
            if (device.root != null) ResetIdentitySection(controller)
        }
        is DeviceState.Ready -> if (device.recoveryRequired) {
            val save = rememberRecoverySaver(controller)
            Notice(
                icon = LucideR.drawable.lucide_ic_key_round,
                title = stringResource(R.string.dm_recovery_setup_title),
                body = stringResource(R.string.dm_recovery_setup_body),
                error = controller.actionError ?: controller.notice,
            ) {
                Button(onClick = save, enabled = !controller.busy, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.dm_create_recovery))
                }
            }
        } else {
            ConversationList(controller, device, onCompose)
        }
    }
}

/** Which conversations the list shows. */
private enum class ChatFilter(@StringRes val label: Int, @StringRes val empty: Int) {
    All(R.string.dm_filter_all, R.string.messages_empty),
    Requests(R.string.dm_filter_requests, R.string.dm_no_requests),
    Unread(R.string.dm_filter_unread, R.string.dm_no_unread),
}

private fun Conversation.shownIn(filter: ChatFilter, selfId: String) = when (filter) {
    ChatFilter.All -> !isRequestFor(selfId) && !isBlockedBy(selfId)
    ChatFilter.Requests -> isRequestFor(selfId) || isBlockedBy(selfId)
    ChatFilter.Unread -> isUnreadFor(selfId)
}

@Composable
private fun ConversationList(controller: DmController, ready: DeviceState.Ready, onCompose: () -> Unit) {
    val selfId = ready.device.userId
    var approving by remember { mutableStateOf<ApprovalRequest?>(null) }
    var filter by rememberSaveable { mutableStateOf(ChatFilter.All) }
    var held by remember { mutableStateOf<String?>(null) }
    val shown = controller.conversations.filter { it.shownIn(filter, selfId) }
    val listState = rememberLazyListState()
    val toTop = LocalMessagesTop.current
    LaunchedEffect(toTop) { if (toTop > 0) listState.animateScrollToItem(0) }
    val newest = remember(controller.conversations, filter) { shown.maxOfOrNull { it.lastMessageAtMillis ?: 0L } ?: 0L }
    var seenNewest by rememberSaveable { mutableStateOf(0L) }
    LaunchedEffect(newest) {
        val arrived = newest > seenNewest
        seenNewest = newest
        if (!arrived) return@LaunchedEffect
        if (listState.firstVisibleItemIndex == 0) listState.requestScrollToItem(0) else listState.animateScrollToItem(0)
    }
    JellyRadio(
        items = ChatFilter.entries,
        selected = filter,
        onSelect = { filter = it },
        modifier = Modifier.padding(start = 2.dp, bottom = 6.dp),
    ) { entry, on ->
        val count = when (entry) {
            ChatFilter.All -> 0
            ChatFilter.Requests -> controller.conversations.count { it.isRequestFor(selfId) }
            ChatFilter.Unread -> controller.conversations.count { it.isUnreadFor(selfId) }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(entry.label))
            if (count > 0) JellyCount(count, on)
        }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 8.dp, bottom = LocalFloatingNavPadding.current),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        items(ready.requests, key = { "request:" + it.device.id }) { request ->
            DeviceRequestCard(request, onApprove = { approving = request })
        }
        (controller.listError ?: controller.actionError)?.let { error ->
            item(key = "error") {
                Text(
                    text = error,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                )
            }
        }
        if (!controller.conversationsLoaded) {
            items(5, key = { "skeleton$it" }, contentType = { "skeleton" }) { ConversationSkeleton(it) }
        } else if (shown.isEmpty() && controller.listError == null) {
            item(key = "empty") {
                Column(
                    Modifier.fillMaxWidth().clip(Corners.lg).clickable(enabled = filter == ChatFilter.All, onClick = onCompose).padding(horizontal = 16.dp, vertical = 40.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        painterResource(LucideR.drawable.lucide_ic_mail),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(24.dp),
                    )
                    Text(
                        text = stringResource(filter.empty),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
        items(shown, key = { it.id }, contentType = { "conversation" }) { conversation ->
            ConversationRow(
                conversation = conversation,
                selfId = selfId,
                typing = controller.typing[conversation.id].orEmpty().isNotEmpty(),
                onClick = { controller.open(conversation.id) },
                onHold = { held = conversation.id },
                modifier = Modifier.animateItem(),
            )
        }
    }
    controller.conversations.find { it.id == held }?.let { ConversationActions(it, selfId, controller) { held = null } }
    approving?.let { request ->
        AlertDialog(
            onDismissRequest = { approving = null },
            title = { Text(stringResource(R.string.device_request_title, request.device.label ?: stringResource(R.string.unnamed_device))) },
            text = { Text(stringResource(R.string.device_request_body, DmCrypto.formatCode(request.code))) },
            confirmButton = {
                TextButton(onClick = {
                    controller.approve(request)
                    approving = null
                }) { Text(stringResource(R.string.approve)) }
            },
            dismissButton = { TextButton(onClick = { approving = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun DeviceRequestCard(request: ApprovalRequest, onApprove: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(LucideR.drawable.lucide_ic_smartphone), contentDescription = null)
            Spacer(Modifier.size(12.dp))
            Text(
                text = stringResource(R.string.device_request_title, request.device.label ?: stringResource(R.string.unnamed_device)),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onApprove) { Text(stringResource(R.string.approve)) }
        }
    }
}

/** What a long press on a chat offers. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ConversationActions(conversation: Conversation, selfId: String, controller: DmController, onDismiss: () -> Unit) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var leaving by remember { mutableStateOf(false) }
    fun choose(action: () -> Unit) {
        scope.launch { sheet.hide() }.invokeOnCompletion {
            onDismiss()
            action()
        }
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet) {
        Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
            Text(
                conversationTitle(conversation, selfId),
                style = MaterialTheme.typography.titleSmall,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
            )
            MenuRow(
                if (conversation.muted) LucideR.drawable.lucide_ic_bell else LucideR.drawable.lucide_ic_bell_off,
                stringResource(if (conversation.muted) R.string.dm_unmute else R.string.dm_mute),
            ) { choose { controller.setMuted(conversation.id, !conversation.muted) } }
            MenuRow(
                if (conversation.isGroup) LucideR.drawable.lucide_ic_users else LucideR.drawable.lucide_ic_shield_check,
                stringResource(if (conversation.isGroup) R.string.dm_group_info else R.string.dm_security_code),
            ) { choose { controller.open(conversation.id, info = true) } }
            val openProfile = LocalOpenProfile.current
            val peer = conversation.peer
            if (!conversation.isGroup && peer != null && openProfile != null) {
                MenuRow(LucideR.drawable.lucide_ic_user, stringResource(R.string.open_profile)) { choose { openProfile(peer.handle) } }
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
            if (conversation.isGroup) {
                MenuRow(LucideR.drawable.lucide_ic_log_out, stringResource(R.string.dm_leave_group), destructive = true) { leaving = true }
            } else {
                MenuRow(LucideR.drawable.lucide_ic_eye_off, stringResource(R.string.dm_close_chat), destructive = true) {
                    choose { controller.closeConversation(conversation.id) }
                }
            }
        }
    }
    if (leaving) {
        AlertDialog(
            onDismissRequest = { leaving = false },
            title = { Text(stringResource(R.string.dm_leave_group)) },
            text = { Text(stringResource(R.string.dm_leave_body)) },
            confirmButton = {
                TextButton(onClick = {
                    leaving = false
                    choose { controller.leaveGroup(conversation.id) }
                }) { Text(stringResource(R.string.dm_leave), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { leaving = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ConversationRow(
    conversation: Conversation,
    selfId: String,
    typing: Boolean,
    onClick: () -> Unit,
    onHold: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val haptics = LocalHapticFeedback.current
    val title = conversationTitle(conversation, selfId)
    val inCall = LocalCalls.current?.of(conversation.id)?.participants?.size ?: 0
    val unread = conversation.unread
    val asked = conversation.inviteStatus == InviteStatus.Pending && conversation.invitedBy == selfId
    val blocked = conversation.isBlockedBy(selfId)
    val preview = when {
        typing -> stringResource(R.string.typing)
        blocked -> stringResource(R.string.dm_blocked)
        conversation.isRequestFor(selfId) -> stringResource(if (conversation.isGroup) R.string.dm_group_invite else R.string.message_request)
        asked -> stringResource(R.string.dm_request_progress, conversation.requestSent, DmSession.REQUEST_LIMIT)
        conversation.inviteStatus == InviteStatus.Declined -> stringResource(R.string.dm_request_declined)
        conversation.isGroup -> pluralStringResource(R.plurals.dm_people, conversation.members.size, conversation.members.size)
        else -> conversation.peer?.handle?.let { "@$it" }.orEmpty()
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(Corners.lg)
            .combinedClickable(
                onClick = onClick,
                onLongClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    onHold()
                },
            )
            .padding(start = 10.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (conversation.isGroup) {
            GroupAvatar(conversation.members.filter { it.id != selfId }.map { it.avatarUrl }, Modifier.size(40.dp))
        } else {
            StatusAvatar(conversation.peer?.avatarUrl, conversation.peer?.id, 40.dp)
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PaintedName(
                    title,
                    conversation.peer?.paint?.definition.takeIf { !conversation.isGroup },
                    star = conversation.peer?.eveStar.takeIf { !conversation.isGroup },
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (unread > 0) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (conversation.muted) {
                    Icon(
                        painterResource(LucideR.drawable.lucide_ic_bell_off),
                        stringResource(R.string.dm_muted),
                        Modifier.padding(start = 6.dp).size(12.dp),
                        tint = colors.onSurfaceVariant,
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (blocked) {
                    Icon(painterResource(LucideR.drawable.lucide_ic_ban), null, Modifier.padding(end = 4.dp).size(12.dp), tint = colors.onSurfaceVariant)
                }
                Text(
                    text = preview,
                    style = MaterialTheme.typography.bodySmall,
                    fontStyle = if (typing) FontStyle.Italic else FontStyle.Normal,
                    color = if (unread > 0 || typing) colors.onSurface else colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            conversation.lastMessageAtMillis?.let {
                Text(shortTime(it), fontSize = 10.5.sp, color = colors.onSurfaceVariant, maxLines = 1)
            }
            if (inCall > 0) {
                Box(
                    Modifier.size(20.dp).clip(CircleShape).background(colors.surfaceVariant),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painterResource(LucideR.drawable.lucide_ic_volume_2),
                        pluralStringResource(R.plurals.call_people, inCall, inCall),
                        Modifier.size(12.dp),
                        tint = CallGreen,
                    )
                }
            } else if (unread > 0) {
                val label = stringResource(R.string.unread_count, unread)
                Box(
                    modifier = Modifier
                        .widthIn(min = 20.dp)
                        .height(20.dp)
                        .clip(CircleShape)
                        .background(colors.primary)
                        .padding(horizontal = 6.dp)
                        .semanticsLabel(label),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (unread > 99) "99+" else unread.toString(),
                        color = colors.onPrimary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

private val TimeOfDay = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
private val Weekday = DateTimeFormatter.ofPattern("EEE")
private val MonthDay = DateTimeFormatter.ofPattern("MMM d")

private fun shortTime(millis: Long): String {
    val zone = ZoneId.systemDefault()
    val at = Instant.ofEpochMilli(millis).atZone(zone)
    val today = LocalDate.now(zone)
    return when {
        at.toLocalDate() == today -> TimeOfDay.format(at)
        System.currentTimeMillis() - millis < 6 * 86_400_000L -> Weekday.format(at)
        else -> MonthDay.format(at)
    }
}

@Composable
private fun ConversationSkeleton(index: Int) {
    val names = listOf(96.dp, 128.dp, 80.dp, 112.dp, 104.dp)
    Skeleton(Modifier.fillMaxWidth().padding(start = 10.dp, end = 12.dp, top = 8.dp, bottom = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Bone(40.dp, 40.dp, shape = RoundedCornerShape(30))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Bone(names[index % names.size], 14.dp)
                Bone(64.dp, 12.dp)
            }
            Bone(28.dp, 10.dp, modifier = Modifier.align(Alignment.Top))
        }
    }
}

@Composable
private fun InboxSkeleton() {
    Column(Modifier.fillMaxSize()) {
        Skeleton(Modifier.padding(start = 16.dp, top = 5.dp, bottom = 11.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Bone(40.dp, 28.dp, shape = CircleShape)
                Bone(76.dp, 28.dp, shape = CircleShape)
                Bone(64.dp, 28.dp, shape = CircleShape)
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            repeat(6) { ConversationSkeleton(it) }
        }
    }
}

/** The group's name, or who's in it besides the viewer. */
fun Conversation.title(context: Context, selfId: String): String =
    name
        ?: peer?.displayName
        ?: members.filter { it.id != selfId }.joinToString(", ") { it.displayName }.ifEmpty { context.getString(R.string.group_chat) }

@Composable
fun conversationTitle(conversation: Conversation, selfId: String): String = conversation.title(LocalContext.current, selfId)

/** A centered message with an icon, optional title, a code to compare, and actions. */
@Composable
internal fun Notice(
    icon: Int,
    body: String,
    title: String? = null,
    code: String? = null,
    error: String? = null,
    actions: @Composable () -> Unit = {},
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 24.dp, end = 24.dp, bottom = LocalFloatingNavPadding.current),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
    ) {
        Box(
            modifier = Modifier.size(64.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(icon), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(28.dp))
        }
        title?.let { Text(it, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center) }
        Text(body, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        code?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.headlineSmall,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier
                    .clip(Corners.xl)
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            )
        }
        actions()
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center) }
    }
}

private fun Modifier.semanticsLabel(label: String): Modifier =
    this.then(Modifier.semantics { contentDescription = label })
