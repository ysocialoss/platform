package cc.ysocial.android.celebrations

import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import cc.ysocial.shared.api.CelebrationsApi
import cc.ysocial.shared.contract.Celebrations
import cc.ysocial.shared.network.ApiError
import kotlin.random.Random
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class CelebrationsController(
    private val api: CelebrationsApi,
    private val scope: CoroutineScope,
) {
    var today by mutableStateOf(Celebrations())
        private set

    /** The server's clock when it was last read, and this phone's uptime then. */
    private var clock: Pair<Long, Long>? = null
    private var refreshing: Job? = null

    /** The server's time now; the phone's while it isn't known. */
    fun nowMillis(): Long {
        val (server, uptime) = clock ?: return System.currentTimeMillis()
        return server + SystemClock.elapsedRealtime() - uptime
    }

    fun start() {
        refreshing?.cancel()
        refreshing = scope.launch {
            while (true) {
                refresh()
                delay(untilNextRefresh())
            }
        }
    }

    fun stop() {
        refreshing?.cancel()
        refreshing = null
    }

    suspend fun refresh() {
        val next = try {
            api.today()
        } catch (_: ApiError) {
            return
        }
        next.now?.let(Instant::parseOrNull)?.let { clock = it.toEpochMilliseconds() to SystemClock.elapsedRealtime() }
        // The time alone doesn't change what's shown.
        today = next.copy(now = null)
    }

    private fun untilNextRefresh(): Long {
        val change = today.nextChange?.let(Instant::parseOrNull) ?: return REFRESH_MS
        return refreshDelay(change.toEpochMilliseconds() - nowMillis(), Random.nextLong(100, 1600))
    }
}

internal const val REFRESH_MS = 5 * 60_000L

internal fun refreshDelay(untilChange: Long, spread: Long): Long =
    if (untilChange <= 0) REFRESH_MS else (untilChange + spread).coerceAtMost(REFRESH_MS)

/** Null in previews. */
val LocalCelebrations = staticCompositionLocalOf<CelebrationsController?> { null }
