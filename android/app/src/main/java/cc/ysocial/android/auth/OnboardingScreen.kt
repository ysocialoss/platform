package cc.ysocial.android.auth

import cc.ysocial.android.ui.components.caretBrush
import android.content.pm.PackageManager
import android.Manifest
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import cc.ysocial.android.ui.components.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import cc.ysocial.android.R
import cc.ysocial.android.celebrations.Wordmark
import cc.ysocial.android.landing.Sticker
import cc.ysocial.android.landing.StickerButton
import cc.ysocial.android.landing.display
import cc.ysocial.android.landing.springPress
import cc.ysocial.android.landing.stickerCut
import cc.ysocial.android.landing.stickerLink
import cc.ysocial.android.profile.edit.HandleStatus
import cc.ysocial.android.profile.edit.rememberHandleStatus
import cc.ysocial.android.ui.components.TextButton
import cc.ysocial.shared.api.AccountApi
import com.composables.icons.lucide.R as LucideR

/** What someone new chose while signing up. */
data class SignUp(
    val handle: String,
    val displayName: String,
    val pronouns: String,
    /** A feed that learns what they like, or the latest posts. */
    val personalize: Boolean,
    val notify: Boolean,
)

private val pronounPresets = listOf("she/her", "he/him", "they/them", "any")
private const val STEPS = 3
private const val PRONOUNS_LIMIT = 80

/** First sign-in, in three steps: the handle, a bit about them, and how their feed should work. */
@Composable
fun OnboardingScreen(
    suggestedHandle: String,
    suggestedDisplayName: String,
    /** `open`, `paused` or `blocked`: see [cc.ysocial.shared.contract.Session.Onboarding]. */
    signup: String,
    account: AccountApi,
    invitedBy: String?,
    /** Whether this phone can get notifications. */
    canNotify: Boolean,
    busy: Boolean,
    error: AuthError?,
    onSubmit: (SignUp) -> Unit,
    onSignOut: () -> Unit,
    onDiscard: () -> Unit,
) {
    var step by rememberSaveable { mutableIntStateOf(0) }
    var handle by rememberSaveable { mutableStateOf(suggestedHandle.lowercase()) }
    var displayName by rememberSaveable { mutableStateOf(suggestedDisplayName) }
    var preset by rememberSaveable { mutableStateOf<String?>(null) }
    var customPronouns by rememberSaveable { mutableStateOf<String?>(null) }
    var notify by rememberSaveable { mutableStateOf(false) }
    var picked by rememberSaveable { mutableStateOf<Boolean?>(null) }
    var discarding by rememberSaveable { mutableStateOf(false) }
    val status = rememberHandleStatus(account, handle, current = "")
    BackHandler(enabled = step > 0 && !busy) { step-- }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
            Row(
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Wordmark(width = 88.dp)
                Spacer(Modifier.weight(1f))
                TopLink(R.string.onboarding_discard, enabled = !busy) { discarding = true }
                TopLink(R.string.sign_out, enabled = !busy, onClick = onSignOut)
            }
            if (signup == "paused" || signup == "blocked") {
                SignupClosed(blocked = signup == "blocked")
            } else {
                AnimatedContent(step, Modifier.weight(1f), label = "step") { shown ->
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 20.dp)) {
                        Steps(shown)
                        when (shown) {
                            0 -> HandleStep(
                                handle = handle,
                                onHandle = { handle = it },
                                displayName = displayName,
                                onDisplayName = { displayName = it },
                                status = status,
                                invitedBy = invitedBy,
                            )
                            1 -> AboutStep(
                                preset = preset,
                                onPreset = {
                                    preset = it
                                    customPronouns = null
                                },
                                custom = customPronouns,
                                onCustom = {
                                    preset = null
                                    customPronouns = it
                                },
                                canNotify = canNotify,
                                notify = notify,
                                onNotify = { notify = it },
                            )
                            else -> FeedStep(picked = picked, busy = busy, error = error) { picked = it }
                        }
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(start = 16.dp, end = 24.dp, top = 8.dp, bottom = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (step > 0) BackLink(enabled = !busy) { step-- }
                    Spacer(Modifier.weight(1f))
                    val last = step == STEPS - 1
                    StickerButton(
                        text = stringResource(if (last) R.string.onboarding_finish else R.string.continue_label),
                        onClick = {
                            when {
                                !last -> step++
                                else -> picked?.let { personalize ->
                                    onSubmit(SignUp(handle, displayName.trim(), (customPronouns ?: preset).orEmpty().trim(), personalize, notify))
                                }
                            }
                        },
                        enabled = when (step) {
                            0 -> status == HandleStatus.Available || status == HandleStatus.Unknown
                            1 -> true
                            else -> picked != null && !busy
                        },
                        rotation = 0f,
                        trailingIcon = if (last) null else LucideR.drawable.lucide_ic_arrow_right,
                    )
                }
            }
        }
    }
    if (discarding) {
        AlertDialog(
            onDismissRequest = { if (!busy) discarding = false },
            title = { Text(stringResource(R.string.onboarding_discard_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.onboarding_discard_body))
                    ErrorText(error)
                }
            },
            confirmButton = {
                TextButton(onClick = onDiscard, enabled = !busy) {
                    Text(stringResource(R.string.onboarding_discard), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { discarding = false }, enabled = !busy) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun SignupClosed(blocked: Boolean) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            stringResource(if (blocked) R.string.signup_blocked_title else R.string.signups_paused_title),
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
        )
        Text(
            stringResource(if (blocked) R.string.error_signup_blocked else R.string.signups_paused_body),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun TopLink(text: Int, enabled: Boolean, onClick: () -> Unit) = TextButton(onClick = onClick, enabled = enabled) {
    Text(stringResource(text), color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.SemiBold)
}

@Composable
private fun BackLink(enabled: Boolean, onClick: () -> Unit) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        Modifier
            .clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(painterResource(LucideR.drawable.lucide_ic_arrow_left), null, Modifier.size(16.dp), tint = muted)
        Text(stringResource(R.string.back), fontWeight = FontWeight.SemiBold, color = muted)
    }
}

@Composable
private fun Steps(current: Int) {
    val labels = listOf(R.string.handle, R.string.onboarding_step_you, R.string.onboarding_step_feed)
    Row(
        Modifier.padding(bottom = 22.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        StepDot(number = 1, done = true, current = false)
        labels.forEachIndexed { at, label ->
            Box(Modifier.width(22.dp).height(2.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant))
            StepDot(number = at + 2, done = at < current, current = at == current)
            if (at == current) Text(stringResource(label), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun StepDot(number: Int, done: Boolean, current: Boolean) {
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier
            .size(26.dp)
            .clip(CircleShape)
            .background(
                when {
                    done -> colors.onSurface
                    current -> Sticker.Brand
                    else -> colors.surfaceVariant
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (done) {
            Icon(painterResource(LucideR.drawable.lucide_ic_check), null, Modifier.size(14.dp), tint = colors.surface)
        } else {
            Text(
                number.toString(),
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (current) Sticker.Forest else colors.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun Heading(title: Int, body: Int) {
    Text(
        stringResource(title),
        style = display(36.sp, lineHeight = 0.95f, spacing = -0.035f),
        color = MaterialTheme.colorScheme.onBackground,
        modifier = Modifier.semantics { heading() },
    )
    Text(
        stringResource(body),
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 10.dp),
    )
}

@Composable
private fun FieldLabel(text: String, optional: Boolean = false) {
    Row(
        Modifier.padding(top = 22.dp, bottom = 8.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(text, fontSize = 15.sp, fontWeight = FontWeight(650))
        if (optional) {
            Text(
                stringResource(R.string.optional),
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun InputBox(
    value: String,
    onValueChange: (String) -> Unit,
    keyboardOptions: KeyboardOptions,
    prefix: String? = null,
    placeholder: String? = null,
    trailing: @Composable (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(16.dp)
    var focused by remember { mutableStateOf(false) }
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
        cursorBrush = caretBrush(),
        keyboardOptions = keyboardOptions,
        modifier = Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused },
        decorationBox = { field ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .clip(shape)
                    .background(colors.surfaceVariant)
                    .border(2.dp, if (focused) colors.outline else Color.Transparent, shape)
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (prefix != null) Text(prefix, color = colors.onSurfaceVariant, fontWeight = FontWeight.SemiBold)
                Box(Modifier.weight(1f)) {
                    if (value.isEmpty() && placeholder != null) {
                        Text(placeholder, style = MaterialTheme.typography.bodyLarge, color = colors.onSurfaceVariant)
                    }
                    field()
                }
                trailing?.invoke()
            }
        },
    )
}

@Composable
private fun InvitedBy(name: String) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.padding(bottom = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            Modifier.size(26.dp).clip(CircleShape).background(colors.surfaceVariant).border(2.dp, colors.background, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(name.take(1).uppercase(), fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
        Text(
            stringResource(R.string.onboarding_invited_by, name),
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            color = colors.onSurfaceVariant,
        )
    }
}

@Composable
private fun HandleStep(
    handle: String,
    onHandle: (String) -> Unit,
    displayName: String,
    onDisplayName: (String) -> Unit,
    status: HandleStatus,
    invitedBy: String?,
) {
    if (invitedBy != null) InvitedBy(invitedBy)
    Heading(R.string.onboarding_handle_title, R.string.onboarding_handle_body)
    val good = stickerLink()
    val bad = MaterialTheme.colorScheme.error
    FieldLabel(stringResource(R.string.handle))
    InputBox(
        value = handle,
        onValueChange = { onHandle(it.trim().lowercase().take(32)) },
        prefix = "@",
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.None,
            autoCorrectEnabled = false,
            keyboardType = KeyboardType.Ascii,
            imeAction = ImeAction.Next,
        ),
        trailing = {
            when (status) {
                HandleStatus.Available -> Icon(painterResource(LucideR.drawable.lucide_ic_check), null, Modifier.size(18.dp), tint = good)
                HandleStatus.Checking -> CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                HandleStatus.Taken -> Icon(painterResource(LucideR.drawable.lucide_ic_x), null, Modifier.size(18.dp), tint = bad)
                else -> Unit
            }
        },
    )
    val invalid = status == HandleStatus.Invalid && handle.isNotEmpty()
    Text(
        stringResource(
            when (status) {
                HandleStatus.Available -> R.string.onboarding_handle_free
                HandleStatus.Taken -> R.string.onboarding_handle_taken
                HandleStatus.Checking -> R.string.onboarding_handle_checking
                else -> R.string.handle_rules
            },
        ),
        fontSize = 13.sp,
        fontWeight = if (status == HandleStatus.Available || status == HandleStatus.Taken || invalid) FontWeight.SemiBold else FontWeight.Normal,
        color = when {
            status == HandleStatus.Available -> good
            status == HandleStatus.Taken || invalid -> bad
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        },
        modifier = Modifier.padding(top = 8.dp, start = 4.dp),
    )
    FieldLabel(stringResource(R.string.onboarding_display_name), optional = true)
    InputBox(
        value = displayName,
        onValueChange = { onDisplayName(it.take(80)) },
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AboutStep(
    preset: String?,
    onPreset: (String?) -> Unit,
    custom: String?,
    onCustom: (String) -> Unit,
    canNotify: Boolean,
    notify: Boolean,
    onNotify: (Boolean) -> Unit,
) {
    Heading(R.string.onboarding_you_title, R.string.onboarding_you_body)
    FieldLabel(stringResource(R.string.profile_pronouns))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        PronounChip(stringResource(R.string.onboarding_pronouns_skip), preset == null && custom == null) { onPreset(null) }
        pronounPresets.forEach { PronounChip(it, preset == it) { onPreset(it) } }
        PronounChip(stringResource(R.string.onboarding_pronouns_other), custom != null) { onCustom(custom.orEmpty()) }
    }
    if (custom != null) {
        Spacer(Modifier.height(10.dp))
        InputBox(
            value = custom,
            onValueChange = { onCustom(it.take(PRONOUNS_LIMIT)) },
            placeholder = stringResource(R.string.profile_pronouns_placeholder),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, imeAction = ImeAction.Done),
        )
    }
    if (canNotify) {
        Spacer(Modifier.height(22.dp))
        NotifyRow(notify, onNotify)
    }
}

@Composable
private fun PronounChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    Text(
        label,
        fontSize = 15.sp,
        fontWeight = FontWeight.SemiBold,
        color = if (selected) colors.background else colors.onSurface,
        modifier = Modifier
            .springPress(interaction)
            .clip(CircleShape)
            .background(if (selected) colors.onSurface else colors.surfaceVariant)
            .clickable(interaction, indication = null, role = Role.Button, onClick = onClick)
            .semantics { this.selected = selected }
            .padding(horizontal = 15.dp, vertical = 9.dp),
    )
}

/** Asks the phone for permission as soon as it's switched on. */
@Composable
private fun NotifyRow(notify: Boolean, onNotify: (Boolean) -> Unit) {
    val context = LocalContext.current
    var refused by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        refused = !granted
        onNotify(granted)
    }
    fun change(on: Boolean) {
        refused = false
        val missing = on && Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        if (missing) permission.launch(Manifest.permission.POST_NOTIFICATIONS) else onNotify(on)
    }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(role = Role.Switch) { change(!notify) }
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(painterResource(LucideR.drawable.lucide_ic_bell), null, Modifier.size(20.dp))
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.onboarding_notify), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            Text(
                stringResource(if (refused) R.string.onboarding_notify_refused else R.string.onboarding_notify_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = notify, onCheckedChange = null)
    }
}

@Composable
private fun FeedStep(picked: Boolean?, busy: Boolean, error: AuthError?, onPick: (Boolean) -> Unit) {
    Heading(R.string.feed_choice_title, R.string.feed_choice_body)
    Spacer(Modifier.height(20.dp))
    FeedDataLists()
    Spacer(Modifier.height(12.dp))
    FeedChoices(picked, enabled = !busy, onPick = onPick)
    Spacer(Modifier.height(16.dp))
    LegalText(R.string.onboarding_legal)
    ErrorText(error)
}

/** The two kinds of feed, as cards to pick from. */
@Composable
internal fun FeedChoices(picked: Boolean?, enabled: Boolean, onPick: (Boolean) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        FeedChoice(LucideR.drawable.lucide_ic_sliders_horizontal, R.string.feed_choice_tuned, R.string.feed_choice_tuned_body, picked == true, enabled) { onPick(true) }
        FeedChoice(LucideR.drawable.lucide_ic_clock, R.string.feed_choice_simple, R.string.feed_choice_simple_body, picked == false, enabled) { onPick(false) }
    }
}

@Composable
private fun FeedChoice(icon: Int, title: Int, body: Int, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(20.dp)
    val interaction = remember { MutableInteractionSource() }
    val ink = if (selected) Sticker.Forest else colors.onSurface
    Column(
        Modifier
            .fillMaxWidth()
            .springPress(interaction)
            .then(
                if (selected) Modifier.shadow(8.dp, shape).stickerCut(shape, Sticker.Brand)
                else Modifier.clip(shape).background(colors.surfaceVariant),
            )
            .clickable(interaction, indication = null, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .semantics { this.selected = selected }
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(painterResource(icon), null, Modifier.size(18.dp), tint = ink)
            Text(stringResource(title), style = display(19.sp, weight = 800, lineHeight = 1.1f, spacing = 0f), color = ink)
        }
        Text(
            stringResource(body),
            fontSize = 13.sp,
            color = if (selected) Sticker.Forest.copy(alpha = 0.75f) else colors.onSurfaceVariant,
        )
    }
}

/** What a tuned feed uses, and what's never done with it. */
@Composable
internal fun FeedDataLists() {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        FeedDataList(
            R.string.feed_data_used,
            LucideR.drawable.lucide_ic_eye,
            LucideR.drawable.lucide_ic_check,
            listOf(R.string.feed_data_used_seen, R.string.feed_data_used_actions, R.string.feed_data_used_device),
        )
        FeedDataList(
            R.string.feed_data_never,
            LucideR.drawable.lucide_ic_shield_check,
            LucideR.drawable.lucide_ic_x,
            listOf(R.string.feed_data_never_track, R.string.feed_data_never_sell, R.string.feed_data_never_keep),
        )
    }
}

@Composable
private fun FeedDataList(title: Int, icon: Int, mark: Int, items: List<Int>) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(painterResource(icon), null, Modifier.size(18.dp))
            Text(stringResource(title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Start)
        }
        items.forEach {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(painterResource(mark), null, Modifier.size(14.dp))
                Text(stringResource(it), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
