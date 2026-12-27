package cc.ysocial.android.post

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.IBinder
import androidx.compose.runtime.snapshotFlow
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import cc.ysocial.android.MainActivity
import cc.ysocial.android.R
import cc.ysocial.android.YsocialApp
import cc.ysocial.android.push.PushNotification
import com.composables.icons.lucide.R as LucideR
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

class PostAudioService : Service() {
    private val scope = MainScope()
    private val audio get() = (application as YsocialApp).postMedia.audio
    private lateinit var session: MediaSession
    private var watching = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        session = MediaSession(this, CHANNEL)
        session.setCallback(object : MediaSession.Callback() {
            override fun onPlay() = audio.resumeCurrent()

            override fun onPause() = audio.pause()

            override fun onStop() = audio.stop()

            override fun onSeekTo(pos: Long) {
                val url = audio.current ?: return
                if (audio.durationMs > 0) audio.seek(url, pos.toFloat() / audio.durationMs)
            }

            override fun onCustomAction(action: String, extras: android.os.Bundle?) {
                if (action == ACTION_STOP) audio.stop()
            }
        })
        session.isActive = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_TOGGLE -> if (audio.playing) audio.pause() else audio.resumeCurrent()
            ACTION_STOP -> audio.stop()
        }
        publish()
        val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0
        val shown = runCatching { ServiceCompat.startForeground(this, NOTIFICATION, notification(), type) }
        if (shown.isFailure || audio.track == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!watching) {
            watching = true
            scope.launch {
                snapshotFlow { listOf(audio.track, audio.playing, audio.preparing, audio.durationMs, audio.seeks) }
                    .distinctUntilChanged()
                    .collect {
                        if (audio.track == null) {
                            stopSelf()
                        } else {
                            publish()
                            runCatching { getSystemService(NotificationManager::class.java).notify(NOTIFICATION, notification()) }
                        }
                    }
            }
        }
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) = audio.stop()

    override fun onDestroy() {
        scope.cancel()
        session.release()
        super.onDestroy()
    }

    private fun publish() {
        val track = audio.track ?: return
        session.setMetadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, track.label(this))
                .putString(MediaMetadata.METADATA_KEY_ARTIST, getString(R.string.app_name))
                .putLong(MediaMetadata.METADATA_KEY_DURATION, audio.durationMs)
                .build(),
        )
        val state = when {
            audio.preparing -> PlaybackState.STATE_BUFFERING
            audio.playing -> PlaybackState.STATE_PLAYING
            else -> PlaybackState.STATE_PAUSED
        }
        session.setPlaybackState(
            PlaybackState.Builder()
                .setActions(
                    PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
                        PlaybackState.ACTION_STOP or PlaybackState.ACTION_SEEK_TO,
                )
                .addCustomAction(ACTION_STOP, getString(R.string.close), LucideR.drawable.lucide_ic_x)
                .setState(state, audio.positionMs, if (audio.playing) 1f else 0f)
                .build(),
        )
    }

    private fun notification(): Notification {
        NotificationManagerCompat.from(this).createNotificationChannel(
            NotificationChannelCompat.Builder(CHANNEL, NotificationManagerCompat.IMPORTANCE_LOW)
                .setName(getString(R.string.audio_playback))
                .build(),
        )
        val track = audio.track
        val busy = audio.playing || audio.preparing
        val builder = if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(this, CHANNEL)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(track?.label(this) ?: getString(R.string.audio_playback))
            .setContentIntent(track?.let { open(it.postId) })
            .setDeleteIntent(action(ACTION_STOP))
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOnlyAlertOnce(true)
            .setOngoing(busy)
            .setShowWhen(false)
            .addAction(
                button(
                    if (busy) LucideR.drawable.lucide_ic_pause else LucideR.drawable.lucide_ic_play,
                    getString(if (busy) R.string.audio_pause else R.string.audio_play),
                    ACTION_TOGGLE,
                ),
            )
            .addAction(button(LucideR.drawable.lucide_ic_x, getString(R.string.close), ACTION_STOP))
            .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken).setShowActionsInCompactView(0, 1))
            .build()
    }

    private fun button(icon: Int, title: String, name: String): Notification.Action =
        Notification.Action.Builder(Icon.createWithResource(this, icon), title, action(name)).build()

    private fun action(name: String): PendingIntent =
        PendingIntent.getService(this, name.hashCode(), Intent(this, PostAudioService::class.java).setAction(name), PendingIntent.FLAG_IMMUTABLE)

    private fun open(postId: String): PendingIntent = PendingIntent.getActivity(
        this,
        NOTIFICATION,
        Intent(this, MainActivity::class.java)
            .setAction(PushNotification.ACTION_OPEN)
            .putExtra(PushNotification.EXTRA_PATH, "/posts/$postId")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    companion object {
        private const val CHANNEL = "audio_playback"
        private const val NOTIFICATION = 73
        private const val ACTION_TOGGLE = "toggle"
        private const val ACTION_STOP = "stop"

        fun start(context: Context) {
            runCatching { ContextCompat.startForegroundService(context, Intent(context, PostAudioService::class.java)) }
        }
    }
}
