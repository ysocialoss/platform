package cc.ysocial.android.update

import android.app.Application
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.ConnectivityManager
import android.net.Network
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

sealed interface UpdateStep {
    data object Ready : UpdateStep

    data class Downloading(val fraction: Float?) : UpdateStep

    data object Downloaded : UpdateStep

    data object NeedsPermission : UpdateStep

    data object Installing : UpdateStep

    data class Failed(val reason: UpdateFailure) : UpdateStep
}

enum class UpdateFailure { Network, Checksum, Install, Cancelled }

class AppUpdater(
    private val app: Application,
    manifestUrl: String,
    private val installedVersionCode: Int,
    private val scope: CoroutineScope,
) {
    val enabled = manifestUrl.isNotBlank()
    private val manifest = UpdateManifest(manifestUrl)
    private val dir get() = File(app.cacheDir, "updates")
    private val prefs by lazy { app.getSharedPreferences("updates", Context.MODE_PRIVATE) }
    private val notification by lazy { UpdateNotification(app) }
    private val connectivity get() = app.getSystemService(ConnectivityManager::class.java)

    var available by mutableStateOf<AvailableUpdate?>(null)
        private set

    var step by mutableStateOf<UpdateStep>(UpdateStep.Ready)
        private set

    private var asking by mutableStateOf(false)

    val required get() = available?.requiredFor(installedVersionCode) == true

    val shown get() = available?.takeIf { required || asking }

    private var checking: Job? = null
    private var downloading: Job? = null
    private var installing: Job? = null

    private val busy get() = step is UpdateStep.Downloading || step is UpdateStep.Installing

    fun dismiss() {
        val update = available ?: return
        if (required) return
        asking = false
        if (busy) return
        step = UpdateStep.Ready
        snooze(update)
        UpdateDownloadJob.cancel(app)
    }

    fun onResume() {
        if (!enabled) return
        if (step !is UpdateStep.Downloading) notification.clear()
        if (step == UpdateStep.NeedsPermission && canInstall()) install()
        if (checking?.isActive == true) return
        checking = scope.launch {
            val latest = manifest.latest() ?: return@launch
            if (busy) return@launch
            val update = latest.takeIf { it.newerThan(installedVersionCode) }
            if (update?.versionCode != available?.versionCode) {
                step = UpdateStep.Ready
                asking = false
            }
            available = update
            removeOldDownloads(keep = update)
            if (update == null) UpdateDownloadJob.cancel(app) else offer(update)
        }
    }

    private fun offer(update: AvailableUpdate) {
        if (!canOffer(step, asking)) return
        val downloaded = apkFile(update).exists()
        step = if (downloaded) UpdateStep.Downloaded else UpdateStep.Ready
        when (updateOffer(downloaded, connectivity.isActiveNetworkMetered, snoozed(update), required)) {
            UpdateOffer.Ask -> asking = true
            UpdateOffer.Download -> UpdateDownloadJob.schedule(app, asked = false)
            UpdateOffer.Wait -> Unit
        }
    }

    fun install() {
        val update = available ?: return
        if (busy) return
        val apk = apkFile(update)
        when {
            !apk.exists() -> {
                val started = connectivity.activeNetwork != null && UpdateDownloadJob.schedule(app, asked = true)
                step = if (started) UpdateStep.Downloading(null) else UpdateStep.Failed(UpdateFailure.Network)
            }
            !canInstall() -> step = UpdateStep.NeedsPermission
            installing?.isActive != true -> {
                step = UpdateStep.Installing
                installing = scope.launch {
                    runCatching { withContext(Dispatchers.IO) { commit(apk) } }
                        .onFailure { step = UpdateStep.Failed(UpdateFailure.Install) }
                }
            }
        }
    }

    internal fun download(network: Network?, asked: Boolean, onDone: (retry: Boolean) -> Unit) {
        val previous = downloading
        previous?.cancel()
        downloading = scope.launch {
            withContext(NonCancellable) { previous?.join() }
            ensureActive()
            val latest = available ?: manifest.latest()
            if (latest == null) {
                onDone(true)
                return@launch
            }
            val update = latest.takeIf { available != null || it.newerThan(installedVersionCode) }
            if (update == null) {
                step = UpdateStep.Ready
                onDone(false)
                return@launch
            }
            available = update
            step = UpdateStep.Downloading(null)
            notification.progress(update, null)
            val failure = fetch(update, network)
            if (failure != null) notification.clear()
            when {
                failure == null -> onDownloaded(update, asked)
                asked -> step = UpdateStep.Failed(failure)
                else -> {
                    step = UpdateStep.Ready
                    if (failure == UpdateFailure.Checksum) snooze(update)
                }
            }
            onDone(failure == UpdateFailure.Network && !asked)
        }
    }

    internal fun pauseDownload(asked: Boolean) {
        downloading?.cancel()
        notification.clear()
        step = if (asked) UpdateStep.Downloading(null) else UpdateStep.Ready
    }

    private suspend fun fetch(update: AvailableUpdate, network: Network?): UpdateFailure? = try {
        val apk = apkFile(update)
        if (!apk.exists()) UpdateDownload(update, apk).run(network) {
            step = UpdateStep.Downloading(it)
            notification.progress(update, it)
        }
        null
    } catch (cause: IOException) {
        currentCoroutineContext().ensureActive()
        if (cause is ChecksumMismatch) UpdateFailure.Checksum else UpdateFailure.Network
    }

    private fun onDownloaded(update: AvailableUpdate, asked: Boolean) {
        if (onScreen) notification.clear() else notification.ready(update)
        step = UpdateStep.Downloaded
        if (asked && shown != null && onScreen) install() else asking = true
    }

    private val onScreen get() = ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)

    private fun snooze(update: AvailableUpdate) = prefs.edit {
        putInt(KEY_SNOOZED, update.versionCode)
        putLong(KEY_SNOOZED_UNTIL, System.currentTimeMillis() + SNOOZE_MS)
    }

    private fun snoozed(update: AvailableUpdate) =
        prefs.getInt(KEY_SNOOZED, 0) == update.versionCode && System.currentTimeMillis() < prefs.getLong(KEY_SNOOZED_UNTIL, 0)

    fun openInstallPermission(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${app.packageName}")),
            )
        }
    }

    internal fun onInstallResult(status: Int) {
        if (status == PackageInstaller.STATUS_SUCCESS || status == PackageInstaller.STATUS_PENDING_USER_ACTION) return
        step = UpdateStep.Failed(
            if (status == PackageInstaller.STATUS_FAILURE_ABORTED) UpdateFailure.Cancelled else UpdateFailure.Install,
        )
    }

    private fun canInstall() =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O || app.packageManager.canRequestPackageInstalls()

    private fun apkFile(update: AvailableUpdate) = File(dir, "ysocial-${update.versionCode}.apk")

    private fun commit(apk: File) {
        val installer = app.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(app.packageName)
            setSize(apk.length())
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
        }
        val id = installer.createSession(params)
        try {
            installer.openSession(id).use { session ->
                apk.inputStream().use { input ->
                    session.openWrite("base.apk", 0, apk.length()).use { output ->
                        input.copyTo(output)
                        session.fsync(output)
                    }
                }
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                    (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)
                val callback = PendingIntent.getBroadcast(app, id, Intent(app, UpdateInstallReceiver::class.java), flags)
                session.commit(callback.intentSender)
            }
        } catch (e: Exception) {
            runCatching { installer.abandonSession(id) }
            throw e
        }
    }

    private fun removeOldDownloads(keep: AvailableUpdate?) {
        val keepName = keep?.let { apkFile(it).name }
        dir.listFiles()?.filter { it.name.removeSuffix(UpdateDownload.PARTIAL_SUFFIX) != keepName }?.forEach { it.delete() }
    }

    private companion object {
        const val KEY_SNOOZED = "snoozed"
        const val KEY_SNOOZED_UNTIL = "snoozed_until"
        const val SNOOZE_MS = 24 * 60 * 60 * 1000L
    }
}
