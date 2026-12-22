package cc.ysocial.android.update

import android.app.Activity
import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.LifecycleResumeEffect
import cc.ysocial.android.R
import cc.ysocial.android.ui.components.AlertDialog
import cc.ysocial.android.ui.components.Button
import cc.ysocial.android.ui.components.TextButton
import com.composables.icons.lucide.R as LucideR

@Composable
fun UpdateGate(updater: AppUpdater, content: @Composable () -> Unit) {
    content()
    if (!updater.enabled) return
    LifecycleResumeEffect(updater) {
        updater.onResume()
        onPauseOrDispose {}
    }
    updater.shown?.let { UpdateDialog(updater, it, updater.step, updater.required) }
}

@Composable
private fun UpdateDialog(updater: AppUpdater, update: AvailableUpdate, step: UpdateStep, required: Boolean) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    AlertDialog(
        onDismissRequest = { if (required) (context as? Activity)?.finish() else updater.dismiss() },
        properties = DialogProperties(dismissOnClickOutside = !required),
        icon = { Icon(painterResource(LucideR.drawable.lucide_ic_download), null) },
        title = {
            Text(
                stringResource(
                    when {
                        required -> R.string.update_required_title
                        step == UpdateStep.Downloaded -> R.string.update_ready_title
                        else -> R.string.update_available_title
                    },
                ),
            )
        },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(stringResource(if (required) R.string.update_required_body else R.string.update_available_body, update.versionName))
                update.notes?.let { UpdateChangelog(it) }
                UpdateProgress(update, step)
            }
        },
        confirmButton = {
            when (step) {
                UpdateStep.Ready, UpdateStep.Downloaded -> Button(onClick = updater::install) { Text(stringResource(R.string.update_now)) }
                UpdateStep.NeedsPermission -> Button(onClick = { updater.openInstallPermission(context) }) {
                    Text(stringResource(R.string.update_permission_open))
                }
                is UpdateStep.Failed -> Button(onClick = updater::install) { Text(stringResource(R.string.try_again)) }
                is UpdateStep.Downloading, UpdateStep.Installing -> Unit
            }
        },
        dismissButton = {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                if (step is UpdateStep.Failed && step.reason != UpdateFailure.Cancelled) {
                    TextButton(onClick = { runCatching { uriHandler.openUri(update.url) } }) { Text(stringResource(R.string.update_in_browser)) }
                }
                if (!required && step != UpdateStep.Installing) {
                    TextButton(onClick = updater::dismiss) {
                        Text(stringResource(if (step is UpdateStep.Downloading) R.string.update_hide else R.string.update_later))
                    }
                }
            }
        },
    )
}

@Composable
private fun UpdateProgress(update: AvailableUpdate, step: UpdateStep) {
    val context = LocalContext.current
    when (step) {
        UpdateStep.Ready -> update.size?.let {
            Text(stringResource(R.string.update_size, Formatter.formatShortFileSize(context, it)))
        }
        UpdateStep.Downloaded -> Unit
        is UpdateStep.Downloading -> {
            val fraction = step.fraction
            if (fraction == null) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(stringResource(R.string.update_downloading))
            } else {
                LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                Text(stringResource(R.string.update_downloading_percent, (fraction * 100).toInt()))
            }
        }
        UpdateStep.Installing -> {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(stringResource(R.string.update_installing))
        }
        UpdateStep.NeedsPermission -> Text(stringResource(R.string.update_permission_body))
        is UpdateStep.Failed -> Text(
            stringResource(
                when (step.reason) {
                    UpdateFailure.Network -> R.string.update_failed_network
                    UpdateFailure.Checksum -> R.string.update_failed_checksum
                    UpdateFailure.Install -> R.string.update_failed_install
                    UpdateFailure.Cancelled -> R.string.update_cancelled
                },
            ),
            color = if (step.reason == UpdateFailure.Cancelled) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
        )
    }
}
