package cc.ysocial.android.voicechat

import cc.ysocial.android.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MicToggleSoundTest {
    @Test
    fun soundsLikeWhatTheMicrophoneBecomes() {
        assertEquals(R.raw.mute, micToggleSound(muted = false, deafened = false))
        assertEquals(R.raw.unmute, micToggleSound(muted = true, deafened = false))
    }

    @Test
    fun leavesUndeafeningToItsOwnSound() {
        assertNull(micToggleSound(muted = true, deafened = true))
    }
}
