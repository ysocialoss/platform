package cc.ysocial.android.post

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class AudioTrack(
    val postId: String,
    val authorName: String,
    val fileName: String? = null,
    val audioFile: Boolean = false,
    val onListened: (Long) -> Unit = {},
)

/**
 * Plays audio attached to posts (voice messages, audio files, song previews) by streaming it from
 * its URL. One thing plays at a time: starting another stops the first. State is observable from
 * Compose, keyed by the URL being played.
 */
class PostAudioPlayer(private val context: Context, private val scope: CoroutineScope) {

    /** The URL that is playing, paused, or getting ready to play; null when nothing is. */
    var current by mutableStateOf<String?>(null)
        private set
    var playing by mutableStateOf(false)
        private set
    /** Buffering before the first sound. */
    var preparing by mutableStateOf(false)
        private set
    /** The last URL that failed to play, until it's tried again. */
    var failed by mutableStateOf<String?>(null)
        private set
    var positionMs by mutableLongStateOf(0L)
        private set
    var durationMs by mutableLongStateOf(0L)
        private set

    var track by mutableStateOf<AudioTrack?>(null)
        private set
    var seeks by mutableIntStateOf(0)
        private set

    var inVoiceChat: () -> Boolean = { false }
    var onTrackStarted: () -> Unit = {}

    private var player: MediaPlayer? = null
    private var pauseWhenPrepared = false
    private var speech = true
    private var resumeOnFocus = false
    private var listeningSince: Long? = null
    private var focusRequest: AudioFocusRequest? = null
    private var focused = false
    private val audioManager by lazy { context.getSystemService(AudioManager::class.java) }
    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS -> pause()
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> if (playing) {
                halt()
                resumeOnFocus = true
            }
            AudioManager.AUDIOFOCUS_GAIN -> if (resumeOnFocus) resume()
        }
    }
    private var ticker: Job? = null
    private var noisyRegistered = false

    // Unplugged headphones or a disconnected speaker: pause rather than play out loud.
    private val noisy = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) pause()
        }
    }

    /** How far [url] has played, from 0 to 1; 0 when it isn't the current one. */
    fun progress(url: String): Float =
        if (url == current && durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f

    /** Plays [url], or pauses / resumes it if it's the current one. [speech] picks the audio type. */
    fun toggle(url: String, speech: Boolean, track: AudioTrack? = null) {
        val active = player
        when {
            url != current || active == null -> start(url, speech, track)
            preparing -> stop()
            playing -> pause()
            else -> resume()
        }
    }

    /** Plays [url] from [fraction] (0 to 1) of the way in, stopping whatever else plays. */
    fun play(url: String, speech: Boolean, fraction: Float, track: AudioTrack? = null) =
        start(url, speech, track, fraction.coerceIn(0f, 1f))

    /** Jumps to [fraction] (0 to 1) of [url], if it's the current one and ready. */
    fun seek(url: String, fraction: Float) {
        val active = player ?: return
        if (url != current || preparing || durationMs <= 0) return
        val target = (durationMs * fraction.coerceIn(0f, 1f)).toLong()
        active.seekTo(target.toInt())
        positionMs = target
        seeks++
    }

    fun pause() {
        resumeOnFocus = false
        if (preparing) pauseWhenPrepared = true
        if (playing) halt()
        abandonFocus()
    }

    fun pauseUntracked() {
        if (track == null) pause()
    }

    fun resumeCurrent() {
        if (preparing) pauseWhenPrepared = false else if (!playing) resume()
    }

    private fun halt() {
        val active = player ?: return
        active.pause()
        playing = false
        ticker?.cancel()
        unregisterNoisy()
        endListening()
    }

    private fun endListening() {
        val since = listeningSince ?: return
        listeningSince = null
        track?.onListened?.invoke(SystemClock.elapsedRealtime() - since)
    }

    /** Stops and forgets what was playing. */
    fun stop() {
        ticker?.cancel()
        unregisterNoisy()
        endListening()
        abandonFocus()
        resumeOnFocus = false
        pauseWhenPrepared = false
        track = null
        player?.release()
        player = null
        current = null
        playing = false
        preparing = false
        positionMs = 0
        durationMs = 0
    }

    private fun start(url: String, speech: Boolean, track: AudioTrack?, startFraction: Float = 0f) {
        stop()
        this.speech = speech
        this.track = track
        current = url
        failed = null
        preparing = true
        val created = MediaPlayer()
        player = created
        try {
            created.setAudioAttributes(attributes())
            created.setDataSource(url)
            created.setOnPreparedListener {
                if (player !== it) return@setOnPreparedListener
                preparing = false
                durationMs = it.duration.toLong().coerceAtLeast(0)
                if (startFraction > 0f && durationMs > 0) {
                    positionMs = (durationMs * startFraction).toLong()
                    it.seekTo(positionMs.toInt())
                }
                if (pauseWhenPrepared) pauseWhenPrepared = false else resume()
            }
            created.setOnCompletionListener {
                if (player !== it) return@setOnCompletionListener
                stop()
            }
            created.setOnErrorListener { mp, _, _ ->
                if (player === mp) {
                    stop()
                    failed = url
                }
                true
            }
            created.prepareAsync()
            if (track != null) onTrackStarted()
        } catch (_: Exception) {
            stop()
            failed = url
        }
    }

    private fun resume() {
        val active = player ?: return
        resumeOnFocus = false
        if (!requestFocus()) return
        active.start()
        playing = true
        if (listeningSince == null) listeningSince = SystemClock.elapsedRealtime()
        registerNoisy()
        ticker?.cancel()
        ticker = scope.launch {
            while (isActive) {
                positionMs = active.currentPosition.toLong()
                delay(100)
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun requestFocus(): Boolean {
        if (focused || inVoiceChat()) return true
        val result = if (Build.VERSION.SDK_INT >= 26) {
            val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(attributes())
                .setWillPauseWhenDucked(speech)
                .setOnAudioFocusChangeListener(focusListener)
                .build()
            focusRequest = request
            audioManager.requestAudioFocus(request)
        } else {
            audioManager.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
        }
        focused = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        return focused
    }

    @Suppress("DEPRECATION")
    private fun abandonFocus() {
        if (!focused) return
        focused = false
        val request = focusRequest
        if (Build.VERSION.SDK_INT >= 26 && request != null) {
            audioManager.abandonAudioFocusRequest(request)
        } else {
            audioManager.abandonAudioFocus(focusListener)
        }
    }

    private fun attributes(): AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(if (speech) AudioAttributes.CONTENT_TYPE_SPEECH else AudioAttributes.CONTENT_TYPE_MUSIC)
        .build()

    private fun registerNoisy() {
        if (noisyRegistered) return
        ContextCompat.registerReceiver(
            context,
            noisy,
            IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        noisyRegistered = true
    }

    private fun unregisterNoisy() {
        if (!noisyRegistered) return
        context.unregisterReceiver(noisy)
        noisyRegistered = false
    }
}
