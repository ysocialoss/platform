package cc.ysocial.android.voicechat

import coil3.toBitmap
import coil3.request.allowHardware
import coil3.request.SuccessResult
import coil3.request.ImageRequest
import coil3.SingletonImageLoader
import cc.ysocial.shared.network.MediaUrl
import cc.ysocial.android.BuildConfig
import androidx.core.graphics.drawable.IconCompat
import androidx.core.graphics.createBitmap
import android.graphics.Shader
import android.graphics.PorterDuffXfermode
import android.graphics.PorterDuff
import android.graphics.Paint
import android.graphics.Matrix
import android.graphics.Canvas
import android.graphics.BitmapShader
import android.graphics.Bitmap
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.Manifest
import android.os.Build
import android.os.IBinder
import androidx.compose.runtime.snapshotFlow
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import cc.ysocial.android.MainActivity
import cc.ysocial.android.R
import cc.ysocial.android.YsocialApp
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.MainScope

/**
 * Keeps the app in a voice chat while it isn't on screen, with a notification to mute or leave.
 * Closing the app from the recents leaves the chat, like closing the tab on the web.
 */
class VoiceChatService : Service() {
    private val scope = MainScope()
    private val voiceChat get() = (application as YsocialApp).voiceChat

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_MUTE -> voiceChat.toggleMute()
            ACTION_DEAFEN -> voiceChat.toggleDeafen()
            ACTION_LEAVE -> voiceChat.leave()
            ACTION_STOP_SHARING -> voiceChat.stopSharing()
        }
        val session = voiceChat.session
        // Always first: the system stops an app that asked for this and didn't do it.
        val shown = runCatching { ServiceCompat.startForeground(this, NOTIFICATION, notification(session), type()) }
        if (shown.isFailure || session?.status?.active != true) {
            stopSelf()
            return START_NOT_STICKY
        }
        scope.coroutineContext.cancelChildren()
        val conversationId = session.target.conversationId
        if (conversationId != null && art?.first != conversationId) {
            scope.launch {
                val bitmap = callArt(conversationId)
                art = conversationId to bitmap
                val now = voiceChat.session
                if (bitmap != null && now?.status?.active == true) {
                    runCatching { getSystemService(NotificationManager::class.java).notify(NOTIFICATION, notification(now)) }
                }
            }
        }
        scope.launch {
            snapshotFlow { voiceChat.session?.let { listOf(it.muted, it.deafened, it.status, it.people.size, it.liveSince) } }.distinctUntilChanged().collect {
                val now = voiceChat.session
                if (now?.status?.active == true) runCatching { getSystemService(NotificationManager::class.java).notify(NOTIFICATION, notification(now)) } else stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) = voiceChat.leave()

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    /** The microphone type is only allowed once the microphone is. */
    private fun type(): Int = when {
        Build.VERSION.SDK_INT < 30 -> 0
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED ->
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        else -> ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
    }

    private fun notification(session: VoiceChatSession?): Notification {
        createChannel(this)
        val muted = session?.muted == true
        val deafened = session?.deafened == true
        val title = session?.target?.title?.ifBlank { null } ?: getString(R.string.voice_chat)
        val since = session?.liveSince
        val picture = art?.takeIf { it.first == session?.target?.conversationId }?.second
        val builder = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(
                when (session?.status) {
                    VoiceChatStatus.Live -> when {
                        deafened -> getString(R.string.voice_chat_you_deafened)
                        muted -> getString(R.string.voice_chat_you_muted)
                        session.target.isCall -> getString(R.string.call_in)
                        else -> resources.getQuantityString(R.plurals.voice_chat_people_in, session.people.size, session.people.size)
                    }
                    VoiceChatStatus.Reconnecting -> getString(R.string.voice_chat_reconnecting)
                    else -> getString(R.string.voice_chat_connecting)
                },
            )
            .setContentIntent(open(this))
            .setLargeIcon(picture)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setOngoing(true)
            .setSilent(true)
            .setUsesChronometer(since != null)
            .setShowWhen(since != null)
            .setWhen(since ?: System.currentTimeMillis())
            .addAction(0, getString(if (muted) R.string.voice_chat_unmute else R.string.voice_chat_mute), action(this, ACTION_MUTE))
            .addAction(0, getString(if (deafened) R.string.voice_chat_undeafen else R.string.voice_chat_deafen), action(this, ACTION_DEAFEN))
        if (Build.VERSION.SDK_INT >= 31) {
            builder.setStyle(NotificationCompat.CallStyle.forOngoingCall(Person.Builder().setName(title).setIcon(picture?.let(IconCompat::createWithBitmap)).setImportant(true).build(), action(this, ACTION_LEAVE)))
        } else {
            builder.addAction(0, getString(R.string.voice_chat_leave), action(this, ACTION_LEAVE))
        }
        return builder.build()
    }

    private var art: Pair<String, Bitmap?>? = null

    private suspend fun callArt(conversationId: String): Bitmap? {
        val app = application as YsocialApp
        val dm = runCatching { app.dm }.getOrNull() ?: return null
        val self = dm.ready?.device?.userId
        val conversation = dm.conversations.find { it.id == conversationId } ?: return null
        val urls = (conversation.peer?.let { listOf(it.avatarUrl) } ?: conversation.members.filter { it.id != self }.map { it.avatarUrl })
            .mapNotNull { MediaUrl.resolve(BuildConfig.API_URL, it) }
            .take(2)
        if (urls.isEmpty()) return null
        val loader = SingletonImageLoader.get(this)
        val pictures = urls.mapNotNull { url ->
            val request = ImageRequest.Builder(this).data(url).size(ART_PX).allowHardware(false).build()
            (loader.execute(request) as? SuccessResult)?.image?.toBitmap(ART_PX, ART_PX)
        }
        if (pictures.isEmpty()) return null
        val out = createBitmap(ART_PX, ART_PX)
        val canvas = Canvas(out)
        if (pictures.size == 1) {
            canvas.drawCircle(pictures[0], 0f, 0f, ART_PX.toFloat())
        } else {
            val small = ART_PX * 0.68f
            canvas.drawCircle(pictures[0], 0f, 0f, small)
            val cut = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR) }
            val edge = ART_PX * 0.04f
            canvas.drawCircle(ART_PX - small / 2, ART_PX - small / 2, small / 2 + edge, cut)
            canvas.drawCircle(pictures[1], ART_PX - small, ART_PX - small, small)
        }
        return out
    }

    private fun Canvas.drawCircle(picture: Bitmap, left: Float, top: Float, size: Float) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            shader = BitmapShader(picture, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                setLocalMatrix(Matrix().apply {
                    setScale(size / picture.width, size / picture.height)
                    postTranslate(left, top)
                })
            }
        }
        drawCircle(left + size / 2, top + size / 2, size / 2, paint)
    }

    companion object {
        private const val ART_PX = 192
        private const val CHANNEL = "voice_chat"
        private const val NOTIFICATION = 71
        private const val ACTION_MUTE = "mute"
        private const val ACTION_LEAVE = "leave"
        private const val ACTION_DEAFEN = "deafen"
        private const val ACTION_STOP_SHARING = "stop_sharing"
        const val SHARE_NOTIFICATION = 72

        private fun createChannel(context: Context) = NotificationManagerCompat.from(context).createNotificationChannel(
            NotificationChannelCompat.Builder(CHANNEL, NotificationManagerCompat.IMPORTANCE_LOW).setName(context.getString(R.string.voice_chat)).build(),
        )

        private fun open(context: Context): PendingIntent = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE,
        )

        private fun action(context: Context, name: String): PendingIntent =
            PendingIntent.getService(context, name.hashCode(), Intent(context, VoiceChatService::class.java).setAction(name), PendingIntent.FLAG_IMMUTABLE)

        /** Stays while the others see this screen. */
        fun shareNotification(context: Context): Notification {
            createChannel(context)
            return NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(context.getString(R.string.screen_share_on))
                .setContentIntent(open(context))
                .addAction(0, context.getString(R.string.screen_share_stop), action(context, ACTION_STOP_SHARING))
                .setOngoing(true)
                .setSilent(true)
                .build()
        }

        /** Only from a visible app: that's when the microphone may be used in the background later. */
        fun start(context: Context) {
            runCatching { ContextCompat.startForegroundService(context, Intent(context, VoiceChatService::class.java)) }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, VoiceChatService::class.java))
        }
    }
}
