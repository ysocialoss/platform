package cc.ysocial.android.newyear

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import cc.ysocial.android.celebrations.CelebrationsController
import cc.ysocial.shared.api.NewYearApi
import cc.ysocial.shared.contract.NewYear
import cc.ysocial.shared.contract.NewYearShow
import cc.ysocial.shared.contract.OwnRocket
import cc.ysocial.shared.contract.Rocket
import cc.ysocial.shared.network.ApiError
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

enum class RocketStep { Invite, Build }

/** The viewer's New Year's Eve: their rocket and the show at midnight. */
class NewYearController(
    private val api: NewYearApi,
    private val celebrations: CelebrationsController,
    private val scope: CoroutineScope,
) {
    var viewerId by mutableStateOf<String?>(null)
        private set

    /** Null until it's known. */
    var mine by mutableStateOf<OwnRocket?>(null)
        private set

    /** What the sheet shows, null while it's closed. */
    var step by mutableStateOf<RocketStep?>(null)
        private set

    /** The show that's running. */
    var show by mutableStateOf<NewYearShow?>(null)
        private set
    var starting by mutableStateOf(false)
        private set

    /** Why something the viewer tapped didn't work. */
    var error by mutableStateOf<ApiError?>(null)
        private set

    /** Null outside the season, and for people who can't take part. */
    val season: NewYear? get() = celebrations.today.newYear.takeIf { viewerId != null }
    val builderOpen: Boolean get() = season?.builder == true && mine?.open == true
    val inviteDue: Boolean get() = builderOpen && mine?.invited == false && step == null

    /** Likes throw confetti on New Year's Eve and New Year's Day. */
    val festive: Boolean get() = season?.active == true

    private var loading: Job? = null

    fun nowMillis(): Long = celebrations.nowMillis()

    fun viewerChanged(userId: String?) {
        if (userId == viewerId) return
        loading?.cancel()
        viewerId = userId
        mine = null
        step = null
        show = null
        starting = false
        error = null
    }

    fun load() {
        if (season == null) return
        loading?.cancel()
        loading = scope.launch {
            try {
                mine = api.rocket()
            } catch (_: ApiError) {
                // Read again when the season changes or the app is opened again.
            }
        }
    }

    fun open(next: RocketStep) {
        step = next
    }

    /** Goes on from the invitation to the builder. */
    fun accept() {
        answerInvite()
        step = RocketStep.Build
    }

    fun close() {
        answerInvite()
        step = null
    }

    /** On all of the viewer's devices, so they're asked only once. */
    private fun answerInvite() {
        val current = mine ?: return
        if (current.invited) return
        mine = current.copy(invited = true)
        scope.launch {
            try {
                api.answerInvite()
            } catch (_: ApiError) {
            }
        }
    }

    suspend fun save(rocket: Rocket): Boolean {
        val viewer = viewerId
        return try {
            val saved = api.save(rocket)
            if (viewer == viewerId) mine = saved
            true
        } catch (e: ApiError) {
            if (viewer == viewerId) {
                error = e
                // It may have been locked meanwhile.
                load()
            }
            false
        }
    }

    fun startShow() {
        if (starting || show != null) return
        val viewer = viewerId
        starting = true
        scope.launch {
            try {
                val rockets = api.show()
                if (viewer == viewerId) show = rockets
            } catch (e: ApiError) {
                if (viewer == viewerId) error = e
            } finally {
                if (viewer == viewerId) starting = false
            }
        }
    }

    fun endShow() {
        show = null
    }

    fun errorShown() {
        error = null
    }
}

/** Null in previews. */
val LocalNewYear = staticCompositionLocalOf<NewYearController?> { null }
