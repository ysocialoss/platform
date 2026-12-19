package cc.ysocial.android.changelog

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import cc.ysocial.shared.contract.ChangelogPage
import cc.ysocial.shared.contract.ChangelogRelease
import cc.ysocial.shared.network.decode
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** What the "What's new" popup shows. [releases] is empty when the changelog has nothing for this build. */
data class WhatsNew(val releases: List<ChangelogRelease>, val versionName: String)

class ChangelogController(
    private val client: HttpClient,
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
    private var checkedAt = 0L
    private var newest: Long? = null

    fun check() {
        if (whatsNew != null || checking) return
        if (checkedAt != 0L && SystemClock.elapsedRealtime() - checkedAt < RECHECK_MS) return
        checking = true
        scope.launch {
            try {
                val page = page(null)
                checkedAt = SystemClock.elapsedRealtime()
                val latest = page.newestMillis ?: return@launch
                val seen = prefs.getLong(KEY_SEEN, NONE).takeIf { it != NONE }
                when {
                    seen == null && !installedAsUpdate -> prefs.edit { putLong(KEY_SEEN, latest) }
                    seen == null || latest > seen -> {
                        newest = latest
                        whatsNew = WhatsNew(page.whatsNewSince(seen), versionName)
                    }
                }
            } catch (cause: CancellationException) {
                throw cause
            } catch (_: Exception) {
            } finally {
                checking = false
            }
        }
    }

    /** The popup was read to its end and confirmed. */
    fun confirm() {
        whatsNew = null
        newest?.let { prefs.edit { putLong(KEY_SEEN, it) } }
    }

    /** Every build up to this one, newest first, for the full changelog. */
    suspend fun history(): ChangelogPage {
        var page = page(null)
        while (page.nextCursor != null && page.releases.size < HISTORY_LIMIT) page = page.plus(page(page.nextCursor))
        return page
    }

    private suspend fun page(before: String?): ChangelogPage = client.get("api/changelog") {
        parameter("app", "android")
        parameter("build", versionCode)
        before?.let { parameter("before", it) }
    }.decode()

    companion object {
        private const val KEY_SEEN = "acknowledged_release_at"
        private const val NONE = -1L
        private const val RECHECK_MS = 15 * 60 * 1000L
        private const val HISTORY_LIMIT = 100

        fun create(context: Context, client: HttpClient, versionCode: Int, versionName: String, scope: CoroutineScope): ChangelogController {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            return ChangelogController(
                client = client,
                prefs = context.getSharedPreferences("changelog", Context.MODE_PRIVATE),
                versionCode = versionCode,
                versionName = versionName,
                installedAsUpdate = info.lastUpdateTime > info.firstInstallTime,
                scope = scope,
            )
        }
    }
}
