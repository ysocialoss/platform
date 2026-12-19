package cc.ysocial.android.changelog

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import cc.ysocial.shared.contract.BuildChangelog
import cc.ysocial.shared.network.ApiError
import cc.ysocial.shared.network.HttpClientFactory
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import cc.ysocial.shared.contract.ChangelogPage
import cc.ysocial.shared.contract.ChangelogRelease
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** What the "What's new" popup shows. [releases] is empty when the changelog has nothing for this build. */
data class WhatsNew(val releases: List<ChangelogRelease>, val versionName: String)

class ChangelogController(
    private val read: () -> String,
    private val prefs: SharedPreferences,
    private val versionCode: Int,
    private val versionName: String,
    /** The app was installed as an update over an older build, not freshly. */
    private val installedAsUpdate: Boolean,
    private val scope: CoroutineScope,
) {
    /** The popup to show, or `null`. */
    var whatsNew by mutableStateOf<WhatsNew?>(null)
        private set

    private var checking = false

    fun check() {
        if (whatsNew != null || checking) return
        val stored = prefs.getInt(KEY_VERSION, NONE)
        // Builds before this feature never stored a version: an update over them still counts.
        val updated = if (stored == NONE) installedAsUpdate else stored < versionCode
        if (!updated) {
            // A fresh install has nothing to catch up on.
            if (stored == NONE) prefs.edit { putInt(KEY_VERSION, versionCode) }
            return
        }
        checking = true
        scope.launch {
            try {
                val changelog = load()
                val acknowledged = stored.takeIf { it != NONE }
                val fresh = changelog.releases.any { it.versionCode <= versionCode && (acknowledged == null || it.versionCode > acknowledged) }
                if (fresh) {
                    whatsNew = WhatsNew(changelog.whatsNew(acknowledged, versionCode), versionName)
                } else {
                    prefs.edit { putInt(KEY_VERSION, versionCode) }
                }
            } catch (_: ApiError) {
            } finally {
                checking = false
            }
        }
    }

    /** The popup was read to its end and confirmed. */
    fun confirm() {
        whatsNew = null
        prefs.edit { putInt(KEY_VERSION, versionCode) }
    }

    /** Every build up to this one, newest first, for the full changelog. */
    suspend fun history(): ChangelogPage = load().toPage(versionCode)

    private suspend fun load(): BuildChangelog = withContext(Dispatchers.IO) {
        try {
            HttpClientFactory.json.decodeFromString(BuildChangelog.serializer(), read())
        } catch (cause: IOException) {
            throw ApiError(500, "unexpected_response", "changelog.json", cause = cause)
        } catch (cause: IllegalArgumentException) {
            throw ApiError(500, "unexpected_response", "changelog.json", cause = cause)
        }
    }

    companion object {
        private const val KEY_VERSION = "acknowledged_version_code"
        private const val NONE = -1

        fun create(context: Context, versionCode: Int, versionName: String, scope: CoroutineScope): ChangelogController {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            return ChangelogController(
                read = { context.assets.open("changelog.json").bufferedReader().use { it.readText() } },
                prefs = context.getSharedPreferences("changelog", Context.MODE_PRIVATE),
                versionCode = versionCode,
                versionName = versionName,
                installedAsUpdate = info.lastUpdateTime > info.firstInstallTime,
                scope = scope,
            )
        }
    }
}
