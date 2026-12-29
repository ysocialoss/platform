package cc.ysocial.android.settings

import cc.ysocial.android.ui.components.SlidingPage
import android.provider.DocumentsContract
import android.text.format.Formatter
import android.widget.Toast
import cc.ysocial.android.ui.components.PredictiveBackPage
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Spacer
import cc.ysocial.android.ui.components.Button
import cc.ysocial.android.ui.components.OutlinedButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import cc.ysocial.android.ui.components.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import cc.ysocial.android.account.AccountApis
import cc.ysocial.android.dm.DmController
import cc.ysocial.android.R
import cc.ysocial.android.relations.RelationsController
import cc.ysocial.android.share.openInBrowser
import cc.ysocial.android.ui.errorMessage
import cc.ysocial.shared.api.AccountApi
import cc.ysocial.shared.api.DataExportFile
import cc.ysocial.shared.api.DataExportState
import cc.ysocial.shared.api.FeedApi
import cc.ysocial.shared.network.ApiError
import com.composables.icons.lucide.R as LucideR
import java.text.DateFormat
import java.util.Date
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import cc.ysocial.android.auth.legalPage

/**
 * Read receipts, blocked accounts, chat devices, what the feed learns from, and the viewer's data.
 * Until the account is [approved] there's only the data.
 */
@Composable
internal fun PrivacySettings(
    apis: AccountApis,
    dm: DmController,
    approved: Boolean,
    onBlockedAccounts: () -> Unit,
    onModeration: () -> Unit,
) {
    val context = LocalContext.current
    if (approved) {
        LaunchedEffect(Unit) { dm.loadPreferences() }
        val preferences = dm.preferences
        SettingsSwitch(
            title = stringResource(R.string.dm_read_receipts),
            description = stringResource(R.string.privacy_read_receipts_body),
            checked = preferences?.readReceipts ?: true,
            enabled = preferences != null && !dm.busy,
            onChange = dm::setReadReceipts,
        )
        dm.actionError?.let { SettingsError(it) }
        SettingsRow(
            title = stringResource(R.string.blocked_accounts),
            description = stringResource(R.string.privacy_blocked_body),
            icon = painterResource(LucideR.drawable.lucide_ic_ban),
            onClick = onBlockedAccounts,
        )
        SettingsRow(
            title = stringResource(R.string.privacy_devices),
            description = stringResource(R.string.privacy_devices_body),
            icon = painterResource(LucideR.drawable.lucide_ic_monitor_smartphone),
            onClick = {
                // Nothing to manage before this phone has its own keys; the Messages tab sets that up.
                if (dm.ready != null) dm.openSettings() else Toast.makeText(context, R.string.privacy_devices_first, Toast.LENGTH_LONG).show()
            },
        )
        FeedActivitySettings(apis.feed)
    }
    YourData(apis.account, onModeration)
    Spacer(Modifier.height(24.dp))
}

@Composable
private fun FeedActivitySettings(api: FeedApi) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var personalized by remember { mutableStateOf<Boolean?>(null) }
    var loadError by remember { mutableStateOf<ApiError?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var clearing by remember { mutableStateOf(false) }
    LaunchedEffect(attempt) {
        loadError = null
        try {
            personalized = api.personalized()
        } catch (failure: ApiError) {
            loadError = failure
        }
    }

    fun act(undo: () -> Unit = {}, action: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                action()
            } catch (failure: ApiError) {
                undo()
                error = errorMessage(context, failure)
            } finally {
                busy = false
            }
        }
    }

    SettingsGroupTitle(stringResource(R.string.feed_activity), help = stringResource(R.string.feed_activity_body))
    TextButton(
        onClick = { openInBrowser(context, legalPage("feed")) },
        modifier = Modifier.padding(horizontal = 4.dp),
    ) { Text(stringResource(R.string.feed_activity_how)) }
    loadError?.let { failure -> SettingsError(errorMessage(failure)) { attempt++ } }
    error?.let { SettingsError(it) }
    SettingsSwitch(
        title = stringResource(R.string.feed_activity_use),
        description = stringResource(R.string.feed_activity_use_body),
        checked = personalized == true,
        enabled = personalized != null && !busy,
        onChange = { on ->
            personalized = on
            act(undo = { personalized = !on }) { personalized = api.setPersonalized(on) }
        },
    )
    OutlinedButton(
        onClick = { clearing = true },
        enabled = !busy,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    ) { Text(stringResource(R.string.feed_activity_clear)) }
    if (clearing) {
        ConfirmDialog(
            title = stringResource(R.string.feed_activity_clear_title),
            text = stringResource(R.string.feed_activity_clear_body),
            confirm = stringResource(R.string.feed_activity_clear),
            onConfirm = {
                clearing = false
                act {
                    api.clearActivity()
                    Toast.makeText(context, R.string.feed_activity_cleared, Toast.LENGTH_SHORT).show()
                }
            },
            onDismiss = { clearing = false },
        )
    }
}

@Composable
private fun YourData(api: AccountApi, onModeration: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<DataExportState?>(null) }
    var busy by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var savingId by rememberSaveable { mutableStateOf<String?>(null) }
    var savingPart by rememberSaveable { mutableIntStateOf(0) }
    var savingBytes by rememberSaveable { mutableLongStateOf(0) }

    fun act(block: suspend () -> Unit) {
        busy = true
        error = null
        scope.launch {
            try {
                block()
            } catch (failure: ApiError) {
                error = errorMessage(context, failure)
            } finally {
                busy = false
            }
        }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val id = savingId
        savingId = null
        if (uri == null || id == null) return@rememberLauncherForActivityResult
        val file = DataExportFile(savingPart, savingBytes)
        saving = true
        act {
            try {
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri, "wt")!!.use { output ->
                        api.downloadDataExport(id, file) { output.write(it) }
                    }
                }
                Toast.makeText(context, R.string.your_data_saved, Toast.LENGTH_SHORT).show()
            } catch (failure: Exception) {
                withContext(NonCancellable + Dispatchers.IO) {
                    runCatching { DocumentsContract.deleteDocument(context.contentResolver, uri) }
                }
                if (failure is CancellationException || failure is ApiError) throw failure
                error = context.getString(R.string.your_data_not_saved)
            } finally {
                saving = false
            }
        }
    }
    LaunchedEffect(Unit) { act { state = api.dataExport() } }
    val pending = state?.isPending == true
    LaunchedEffect(pending) {
        while (pending) {
            delay(EXPORT_POLL_MS)
            runCatching { api.dataExport() }.onSuccess { state = it }
        }
    }

    SettingsGroupTitle(stringResource(R.string.your_data), help = stringResource(R.string.your_data_body))
    Button(
        onClick = { act { state = if (state == null) api.dataExport() else api.requestDataExport() } },
        enabled = !busy && state?.canRequest != false,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Text(
            stringResource(
                when (state?.status) {
                    "queued" -> R.string.your_data_requested
                    "running" -> R.string.your_data_preparing
                    else -> R.string.your_data_request
                },
            ),
        )
    }
    state?.let { current ->
        val text = when {
            !current.available -> stringResource(R.string.your_data_unavailable)
            current.status == "queued" -> current.expectedAt?.let { stringResource(R.string.your_data_queued, formatExportTime(it)) }
            current.status == "failed" -> stringResource(R.string.your_data_failed)
            current.status == "expired" -> stringResource(R.string.your_data_expired)
            else -> null
        }
        text?.let { ExportNote(it) }
        if (!current.isPending) current.nextRequestAt?.let { ExportNote(stringResource(R.string.your_data_next, formatExportTime(it))) }
        current.download?.let { download ->
            ExportNote(stringResource(R.string.your_data_until, formatExportTime(download.expiresAt)))
            download.files.forEach { file ->
                val size = Formatter.formatShortFileSize(context, file.bytes)
                Button(
                    onClick = {
                        savingId = download.id
                        savingPart = file.part
                        savingBytes = file.bytes
                        val suffix = if (download.files.size > 1) "-part-${file.part}-of-${download.files.size}" else ""
                        save.launch("ysocial-${download.readyAt.take(10)}$suffix.zip")
                    },
                    enabled = !busy,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                ) {
                    Text(
                        when {
                            saving && savingPart == file.part -> stringResource(R.string.your_data_downloading)
                            download.files.size > 1 -> stringResource(R.string.your_data_download_part, file.part, download.files.size, size)
                            else -> stringResource(R.string.your_data_download, size)
                        },
                    )
                }
            }
            TextButton(onClick = { deleting = true }, enabled = !busy, modifier = Modifier.padding(horizontal = 16.dp)) {
                Text(stringResource(R.string.your_data_delete))
            }
            if (deleting) {
                ConfirmDialog(
                    title = stringResource(R.string.your_data_delete_title),
                    text = stringResource(R.string.your_data_delete_body),
                    confirm = stringResource(R.string.your_data_delete),
                    onConfirm = {
                        deleting = false
                        act {
                            api.deleteDataExport(download.id)
                            state = api.dataExport()
                        }
                    },
                    onDismiss = { deleting = false },
                )
            }
        }
    }
    error?.let { SettingsError(it) }
    SettingsRow(
        title = stringResource(R.string.moderation_notices),
        description = stringResource(R.string.moderation_notices_body),
        icon = painterResource(LucideR.drawable.lucide_ic_gavel),
        onClick = onModeration,
    )
}

@Composable
private fun ExportNote(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
    )
}

private const val EXPORT_POLL_MS = 30_000L

private fun formatExportTime(iso: String): String =
    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(Instant.parse(iso).toEpochMilliseconds()))

/** [BlockedAccounts] as a page of its own. */
@Composable
fun BlockedAccountsOverlay(visible: Boolean, relations: RelationsController, onClose: () -> Unit) {
    SlidingPage(visible = visible) {
        PredictiveBackPage(onBack = onClose) {
            SettingsPage(title = stringResource(R.string.blocked_accounts), onBack = onClose) { BlockedAccounts(relations) }
        }
    }
}
