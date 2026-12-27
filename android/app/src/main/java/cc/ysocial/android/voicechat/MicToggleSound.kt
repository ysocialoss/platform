package cc.ysocial.android.voicechat

import cc.ysocial.android.R

internal fun micToggleSound(muted: Boolean, deafened: Boolean): Int? = when {
    !muted -> R.raw.mute
    deafened -> null
    else -> R.raw.unmute
}
