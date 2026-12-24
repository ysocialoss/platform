package cc.ysocial.android.events

import cc.ysocial.shared.contract.EventImage
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import cc.ysocial.android.R
import cc.ysocial.android.ui.components.AppTextField
import cc.ysocial.android.ui.components.FieldShape
import cc.ysocial.shared.network.ApiError
import com.composables.icons.lucide.R as LucideR
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val MaxImageBytes = 8 * 1024 * 1024
private val ImageTypes = setOf("image/jpeg", "image/png", "image/webp")
private val UrlPattern = Regex("^https?://\\S+$", RegexOption.IGNORE_CASE)

private sealed interface FieldProblem {
    data class Resource(val id: Int) : FieldProblem
    data class Failure(val error: Throwable) : FieldProblem
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EntryFormSheet(
    api: EventsClient,
    detail: EventDetail,
    submission: OwnSubmission?,
    onDismiss: () -> Unit,
    onSaved: () -> Unit,
) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val slug = detail.slug
    val values = remember { mutableStateMapOf<String, EntryValue>().apply { submission?.data?.let { putAll(it) } } }
    val images = remember {
        mutableStateMapOf<String, EventImage>().apply {
            submission?.let { own ->
                detail.fields.filter { it.type == FieldType.Image }.forEach { field ->
                    val id = (own.data[field.key] as? EntryValue.Text)?.value
                    own.images.firstOrNull { it.id == id }?.let { put(field.key, it) }
                }
            }
        }
    }
    val staged = remember { mutableSetOf<String>() }
    val problems = remember { mutableStateMapOf<String, FieldProblem>() }
    var uploading by remember { mutableStateOf<String?>(null) }
    var picking by remember { mutableStateOf<String?>(null) }
    var failure by remember { mutableStateOf<Throwable?>(null) }
    var saving by remember { mutableStateOf(false) }

    fun set(key: String, value: EntryValue) {
        values[key] = value
        problems.remove(key)
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        val key = picking ?: return@rememberLauncherForActivityResult
        picking = null
        if (uri == null) return@rememberLauncherForActivityResult
        val type = context.contentResolver.getType(uri)
        if (type !in ImageTypes) {
            problems[key] = FieldProblem.Resource(R.string.event_image_type)
            return@rememberLauncherForActivityResult
        }
        uploading = key
        scope.launch {
            try {
                val bytes = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { input -> input.readBytes() }
                }
                when {
                    bytes == null -> problems[key] = FieldProblem.Resource(R.string.event_image_type)
                    bytes.size > MaxImageBytes -> problems[key] = FieldProblem.Resource(R.string.event_image_too_big)
                    else -> {
                        val image = api.uploadImage(slug, bytes, uri.lastPathSegment)
                        staged += image.id
                        images[key] = image
                        set(key, EntryValue.Text(image.id))
                    }
                }
            } catch (error: ApiError) {
                problems[key] = FieldProblem.Failure(error)
            } finally {
                if (uploading == key) uploading = null
            }
        }
    }

    fun dropImage(key: String) {
        val image = images.remove(key)
        set(key, EntryValue.Text(""))
        if (image != null && staged.remove(image.id)) scope.launch { runCatching { api.discardImage(slug, image.id) } }
    }

    fun validate(): Boolean {
        problems.clear()
        for (field in detail.fields) {
            val value = values[field.key]
            val text = (value as? EntryValue.Text)?.value?.trim().orEmpty()
            when {
                field.type == FieldType.Checkbox -> if (field.required && (value as? EntryValue.Flag)?.value != true) {
                    problems[field.key] = FieldProblem.Resource(R.string.event_check_required)
                }
                field.required && text.isEmpty() -> problems[field.key] = FieldProblem.Resource(
                    if (field.type == FieldType.Image) R.string.event_image_required else R.string.event_required,
                )
                field.type == FieldType.Url && text.isNotEmpty() && !UrlPattern.matches(text) ->
                    problems[field.key] = FieldProblem.Resource(R.string.event_url_invalid)
            }
        }
        return problems.isEmpty()
    }

    fun submit() {
        failure = null
        if (!validate()) {
            haptics.performHapticFeedback(HapticFeedbackType.Reject)
            return
        }
        val data = buildMap {
            for (field in detail.fields) {
                val value = values[field.key]
                if (field.type == FieldType.Checkbox) {
                    put(field.key, EntryValue.Flag((value as? EntryValue.Flag)?.value == true))
                } else {
                    val text = (value as? EntryValue.Text)?.value?.trim().orEmpty()
                    if (text.isNotEmpty()) put(field.key, EntryValue.Text(text))
                }
            }
        }
        saving = true
        scope.launch {
            try {
                if (submission != null) api.update(slug, submission.id, data) else api.submit(slug, data)
                staged.clear()
                haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                onSaved()
            } catch (error: ApiError) {
                failure = error
                saving = false
            }
        }
    }

    fun close() {
        staged.forEach { id -> scope.launch { runCatching { api.discardImage(slug, id) } } }
        staged.clear()
        onDismiss()
    }

    ModalBottomSheet(onDismissRequest = ::close, sheetState = sheet) {
        Column(
            verticalArrangement = Arrangement.spacedBy(22.dp),
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .navigationBarsPadding()
                .padding(start = 20.dp, end = 20.dp, bottom = 20.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    stringResource(if (submission != null) R.string.event_form_edit else R.string.event_form_new),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(detail.title, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            detail.fields.forEach { field ->
                FieldInput(
                    api = api,
                    slug = slug,
                    field = field,
                    value = values[field.key],
                    image = images[field.key],
                    uploading = uploading == field.key,
                    problem = problems[field.key],
                    onValue = { set(field.key, it) },
                    onPick = {
                        picking = field.key
                        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    },
                    onRemove = { dropImage(field.key) },
                )
            }
            failure?.let { ErrorLine(eventError(it)) }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(onClick = ::close, modifier = Modifier.weight(1f).height(48.dp)) { Text(stringResource(R.string.cancel)) }
                Button(onClick = ::submit, enabled = !saving && uploading == null, modifier = Modifier.weight(1f).height(48.dp)) {
                    Text(stringResource(if (submission != null) R.string.event_save else R.string.event_send))
                }
            }
        }
    }
}

@Composable
private fun FieldInput(
    api: EventsClient,
    slug: String,
    field: EventField,
    value: EntryValue?,
    image: EventImage?,
    uploading: Boolean,
    problem: FieldProblem?,
    onValue: (EntryValue) -> Unit,
    onPick: () -> Unit,
    onRemove: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val text = (value as? EntryValue.Text)?.value.orEmpty()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (field.type != FieldType.Checkbox) {
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(field.label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                if (!field.required) Text(stringResource(R.string.event_optional), style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
            }
            field.help?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant) }
        }
        when (field.type) {
            FieldType.Text, FieldType.Url -> AppTextField(
                value = text,
                onValueChange = { onValue(EntryValue.Text(it.take(field.maxLength ?: if (field.type == FieldType.Url) 2000 else 200))) },
                singleLine = true,
                isError = problem != null,
                modifier = Modifier.fillMaxWidth(),
            )
            FieldType.LongText -> AppTextField(
                value = text,
                onValueChange = { onValue(EntryValue.Text(it.take(field.maxLength ?: 5000))) },
                minLines = 4,
                isError = problem != null,
                modifier = Modifier.fillMaxWidth(),
            )
            FieldType.Select -> FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                field.choices.forEach { choice ->
                    val on = text == choice
                    Text(
                        choice,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (on) scheme.surface else scheme.onSurface,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(if (on) scheme.onSurface else scheme.onSurface.copy(alpha = 0.07f))
                            .clickable { onValue(EntryValue.Text(if (on) "" else choice)) }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                    )
                }
            }
            FieldType.Checkbox -> Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().clip(FieldShape).clickable { onValue(EntryValue.Flag((value as? EntryValue.Flag)?.value != true)) },
            ) {
                Checkbox(checked = (value as? EntryValue.Flag)?.value == true, onCheckedChange = { onValue(EntryValue.Flag(it)) })
                Column(Modifier.weight(1f)) {
                    Text(field.label, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    field.help?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant) }
                }
            }
            FieldType.Image -> if (image != null) {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(cardFill())) {
                    EventPicture(api.imageUrl(slug, image.id), image, maxHeight = 280.dp)
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(6.dp)) {
                        TextButton(onClick = onPick, enabled = !uploading) { Text(stringResource(R.string.event_change_image)) }
                        TextButton(onClick = onRemove, enabled = !uploading) { Text(stringResource(R.string.event_remove_image)) }
                    }
                }
            } else {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(140.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .border(1.dp, if (problem != null) scheme.error else scheme.outline, RoundedCornerShape(18.dp))
                        .clickable(enabled = !uploading, onClick = onPick),
                ) {
                    if (uploading) {
                        CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                    } else {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(painterResource(LucideR.drawable.lucide_ic_image_plus), null, tint = scheme.onSurfaceVariant)
                            Text(stringResource(R.string.event_add_image), style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
        when (problem) {
            is FieldProblem.Resource -> ErrorLine(stringResource(problem.id))
            is FieldProblem.Failure -> ErrorLine(eventError(problem.error))
            null -> Unit
        }
    }
}
