package cc.ysocial.android.post

import android.content.Context
import cc.ysocial.android.R

fun AudioTrack.label(context: Context): String = if (audioFile) {
    context.getString(R.string.audio_from, fileName?.takeIf { it.isNotBlank() } ?: context.getString(R.string.post_audio), authorName)
} else {
    context.getString(R.string.voice_message_from, authorName)
}
