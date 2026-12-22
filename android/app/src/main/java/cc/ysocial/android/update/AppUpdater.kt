package cc.ysocial.android.update

import android.app.Application
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

sealed interface UpdateStep {
    data object Ready : UpdateStep

    data class Downloading(val fraction: Float?) : UpdateStep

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

    var available by mutableStateOf<AvailableUpdate?>(null)
        private set

    var step by mutableStateOf<UpdateStep>(UpdateStep.Ready)
        private set

    private var dismissedCode by mutableStateOf<Int?>(null)
    private var hidden by mutableStateOf(false)

    val required get() = available?.requiredFor(installedVersionCode) == true

    val shown get() = available?.takeIf { required || (!hidden && it.versionCode != dismissedCode) }

    fun dismiss() {
        if (required) return
        if (busy) hidden = true else dismissedCode = available?.versionCode
    }

    private var checking: Job? = null
    private var installing: Job? = null

    private val busy get() = step is UpdateStep.Downloading || step is UpdateStep.Installing

    fun onResume() {
        if (!enabled) return
        if (step == UpdateStep.NeedsPermission && canInstall()) install()
        if (checking?.isActive == true) return
        checking = scope.launch {
            val update = manifest.newerThan(installedVersionCode)
            when {
                update != null -> {
                    if (update.versionCode != available?.versionCode && !busy) step = UpdateStep.Ready
                    available = update
                }
                !busy -> available = null
            }
            removeOldDownloads(keep = available)
        }
    }

    fun install() {
        val update = available ?: return
        if (installing?.isActive == true) return
        installing = scope.launch {
            val apk = apkFile(update).takeIf { it.exists() } ?: download(update) ?: return@launch
            hidden = false
            if (!canInstall()) {
                step = UpdateStep.NeedsPermission
                return@launch
            }
            step = UpdateStep.Installing
            runCatching { withContext(Dispatchers.IO) { commit(apk) } }
                .onFailure { step = UpdateStep.Failed(UpdateFailure.Install) }
        }
    }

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

    private suspend fun download(update: AvailableUpdate): File? {
        step = UpdateStep.Downloading(null)
        return try {
            withContext(Dispatchers.IO) { fetch(update) }
        } catch (_: ChecksumMismatch) {
            step = UpdateStep.Failed(UpdateFailure.Checksum)
            null
        } catch (_: IOException) {
            step = UpdateStep.Failed(UpdateFailure.Network)
            null
        }
    }

    private fun fetch(update: AvailableUpdate): File {
        dir.mkdirs()
        val target = apkFile(update)
        val partial = File(dir, "${target.name}.part")
        val connection = URL(update.url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            if (connection.responseCode !in 200..299) throw IOException("HTTP ${connection.responseCode}")
            val total = connection.contentLengthLong.takeIf { it > 0 } ?: update.size
            val digest = MessageDigest.getInstance("SHA-256")
            var done = 0L
            var shown = -1
            connection.inputStream.use { input ->
                partial.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        digest.update(buffer, 0, read)
                        done += read
                        if (total != null) {
                            val percent = (done * 100 / total).toInt()
                            if (percent != shown) {
                                shown = percent
                                step = UpdateStep.Downloading(done.toFloat() / total)
                            }
                        }
                    }
                }
            }
            if (total != null && done != total) throw IOException("Got $done of $total bytes")
            val sha = digest.digest().joinToString("") { "%02x".format(it) }
            if (update.sha256 != null && sha != update.sha256) {
                partial.delete()
                throw ChecksumMismatch()
            }
            if (!partial.renameTo(target)) throw IOException("Can't move the download into place")
            return target
        } finally {
            connection.disconnect()
            partial.delete()
        }
    }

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
        dir.listFiles()?.filter { it.name != keepName && !(busy && it.name == "$keepName.part") }?.forEach { it.delete() }
    }

    private class ChecksumMismatch : IOException()
}
