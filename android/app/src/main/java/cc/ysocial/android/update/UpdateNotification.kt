package cc.ysocial.android.update

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.text.format.Formatter
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import cc.ysocial.android.MainActivity
import cc.ysocial.android.R

internal class UpdateNotification(private val context: Context) {
    private val manager = NotificationManagerCompat.from(context)
    private var shownAt = 0L

    fun progress(update: AvailableUpdate, fraction: Float?) {
        val now = SystemClock.elapsedRealtime()
        if (fraction != null && now - shownAt < MIN_INTERVAL_MS) return
        shownAt = now
        val percent = ((fraction ?: 0f) * 100).toInt()
        val size = update.size?.let { Formatter.formatShortFileSize(context, it) }
        show(
            builder(context.getString(R.string.update_notification_downloading, update.versionName))
                .setContentText(size?.let { context.getString(R.string.update_notification_progress, percent, it) })
                .setProgress(100, percent, fraction == null)
                .setCategory(NotificationCompat.CATEGORY_PROGRESS)
                .setOngoing(true),
        )
    }

    fun ready(update: AvailableUpdate) = show(
        builder(context.getString(R.string.update_ready_title))
            .setContentText(context.getString(R.string.update_notification_ready, update.versionName))
            .setAutoCancel(true),
    )

    fun clear() = manager.cancel(ID)

    private fun builder(title: String) = NotificationCompat.Builder(context, CHANNEL)
        .setSmallIcon(R.drawable.ic_notification)
        .setContentTitle(title)
        .setSilent(true)
        .setOnlyAlertOnce(true)
        .setContentIntent(
            PendingIntent.getActivity(
                context,
                ID,
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE,
            ),
        )

    @SuppressLint("MissingPermission")
    private fun show(notification: NotificationCompat.Builder) {
        if (!manager.areNotificationsEnabled()) return
        manager.createNotificationChannel(
            NotificationChannelCompat.Builder(CHANNEL, NotificationManagerCompat.IMPORTANCE_LOW)
                .setName(context.getString(R.string.update_channel))
                .build(),
        )
        manager.notify(ID, notification.build())
    }

    private companion object {
        const val CHANNEL = "updates"
        const val ID = 73
        const val MIN_INTERVAL_MS = 500L
    }
}
