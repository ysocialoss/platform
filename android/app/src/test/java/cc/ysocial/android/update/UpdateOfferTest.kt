package cc.ysocial.android.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateOfferTest {
    private fun offer(downloaded: Boolean = false, metered: Boolean = false, snoozed: Boolean = false, required: Boolean = false) =
        updateOffer(downloaded, metered, snoozed, required)

    @Test
    fun `downloads without asking when unmetered`() = assertEquals(UpdateOffer.Download, offer())

    @Test
    fun `asks before downloading when metered`() {
        assertEquals(UpdateOffer.Ask, offer(metered = true))
        assertEquals(UpdateOffer.Ask, offer(metered = true, required = true))
    }

    @Test
    fun `asks to install once downloaded`() {
        assertEquals(UpdateOffer.Ask, offer(downloaded = true))
        assertEquals(UpdateOffer.Ask, offer(downloaded = true, metered = true))
    }

    @Test
    fun `leaves a snoozed update alone`() {
        assertEquals(UpdateOffer.Wait, offer(snoozed = true))
        assertEquals(UpdateOffer.Wait, offer(downloaded = true, metered = true, snoozed = true))
    }

    @Test
    fun `can't snooze a required update`() = assertEquals(UpdateOffer.Download, offer(snoozed = true, required = true))

    @Test
    fun `offers again after a hidden failure`() {
        assertTrue(canOffer(UpdateStep.Failed(UpdateFailure.Network), asking = false))
        assertFalse(canOffer(UpdateStep.Failed(UpdateFailure.Network), asking = true))
        assertFalse(canOffer(UpdateStep.Downloading(null), asking = false))
        assertFalse(canOffer(UpdateStep.Installing, asking = false))
    }
}
