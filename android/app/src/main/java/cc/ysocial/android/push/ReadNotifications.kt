package cc.ysocial.android.push

import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat

internal data class ShownNotification(val tag: String?, val category: String?)

internal fun tagsToClear(shown: List<ShownNotification>, category: String, read: Set<String>?): List<String> =
    shown.filter { it.category == category }.mapNotNull { it.tag }.filter { read == null || it in read }

fun Context.clearReadActivity(ids: Set<String>?) = clearShown(NotificationCompat.CATEGORY_SOCIAL, ids)

fun Context.clearReadChats(conversationIds: Set<String>?) =
    clearShown(NotificationCompat.CATEGORY_MESSAGE, conversationIds?.mapTo(HashSet()) { "/messages/$it" })

private fun Context.clearShown(category: String, read: Set<String>?) {
    if (read?.isEmpty() == true) return
    val shown = runCatching { getSystemService(NotificationManager::class.java).activeNotifications }.getOrNull() ?: return
    val manager = NotificationManagerCompat.from(this)
    tagsToClear(shown.map { ShownNotification(it.tag, it.notification.category) }, category, read).forEach { manager.cancel(it, 0) }
}
