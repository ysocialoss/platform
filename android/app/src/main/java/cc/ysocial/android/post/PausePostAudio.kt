package cc.ysocial.android.post

import android.content.Context
import androidx.core.content.ContextCompat
import cc.ysocial.android.YsocialApp

fun Context.pausePostAudio() {
    val app = applicationContext as? YsocialApp ?: return
    ContextCompat.getMainExecutor(app).execute { app.postMedia.audio.pause() }
}
