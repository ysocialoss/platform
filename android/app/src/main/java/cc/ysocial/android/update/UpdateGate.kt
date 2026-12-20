package cc.ysocial.android.update

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import cc.ysocial.android.ui.components.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import cc.ysocial.android.ui.components.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.lifecycle.compose.LifecycleResumeEffect
import cc.ysocial.android.R
import cc.ysocial.android.auth.AuthPage

@Composable
fun UpdateGate(updater: AppUpdater, content: @Composable () -> Unit) {
    if (!updater.enabled) {
        content()
        return
    }
    LifecycleResumeEffect(updater) {
        updater.onResume()
        onPauseOrDispose {}
    }
    Box {
        content()
        updater.shown?.let { UpdateScreen(updater, it, updater.step, updater.required) }
    }
}

@Composable
private fun UpdateScreen(updater: AppUpdater, update: AvailableUpdate, step: UpdateStep, required: Boolean) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    BackHandler { if (required) (context as? Activity)?.finish() else updater.dismiss() }
    // AuthPage's Surface fills the screen and takes all touches, so the app underneath stays blocked.
    AuthPage {
        Text(
            stringResource(if (required) R.string.update_required_title else R.string.update_available_title),
            style = MaterialTheme.typography.headlineSmall,
        )
        Text(
            stringResource(if (required) R.string.update_required_body else R.string.update_available_body, update.versionName),
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
        )
        update.notes?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        }
        when (step) {
            is UpdateStep.Downloading -> {
                val fraction = step.fraction
                if (fraction == null) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                } else {
                    LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                }
                Text(
                    if (fraction == null) stringResource(R.string.update_downloading)
                    else stringResource(R.string.update_downloading_percent, (fraction * 100).toInt()),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            UpdateStep.Installing -> {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(stringResource(R.string.update_installing), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            UpdateStep.NeedsPermission -> {
                Text(stringResource(R.string.update_permission_body), style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
                Button(onClick = { updater.openInstallPermission(context) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.update_permission_open))
                }
            }
            UpdateStep.Ready, is UpdateStep.Failed -> {
                (step as? UpdateStep.Failed)?.let {
                    Text(
                        stringResource(
                            when (it.reason) {
                                UpdateFailure.Network -> R.string.update_failed_network
                                UpdateFailure.Checksum -> R.string.update_failed_checksum
                                UpdateFailure.Install -> R.string.update_failed_install
                                UpdateFailure.Cancelled -> R.string.update_cancelled
                            },
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (it.reason == UpdateFailure.Cancelled) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                        textAlign = TextAlign.Center,
                    )
                }
                Button(onClick = updater::install, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(if (step is UpdateStep.Failed) R.string.try_again else R.string.update_required_download))
                }
                if (step is UpdateStep.Failed && step.reason != UpdateFailure.Cancelled) {
                    TextButton(onClick = { runCatching { uriHandler.openUri(update.url) } }) {
                        Text(stringResource(R.string.update_in_browser))
                    }
                }
                if (!required) {
                    TextButton(onClick = updater::dismiss) {
                        Text(stringResource(R.string.update_later))
                    }
                }
            }
        }
    }
}
