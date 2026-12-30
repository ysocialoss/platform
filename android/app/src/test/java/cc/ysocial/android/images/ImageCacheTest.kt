package cc.ysocial.android.images

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageCacheTest {
    @Test
    fun onlySuccessfulResponsesAreKept() {
        assertTrue(listOf(200, 204, 304).all(::isCacheableImageStatus))
        assertFalse(listOf(300, 301, 404, 405, 410, 414, 500, 501, 503).any(::isCacheableImageStatus))
    }

    private fun load(results: List<String>, cached: Boolean): Pair<String, Int> = runBlocking {
        var loads = 0
        val result = retryAfterEviction(load = { results[loads++] }, failed = { it == "error" }, evict = { cached })
        result to loads
    }

    @Test
    fun aFailingCachedCopyIsDroppedAndFetchedOnceMore() {
        assertEquals("image" to 2, load(listOf("error", "image"), cached = true))
        assertEquals("error" to 2, load(listOf("error", "error"), cached = true))
    }

    @Test
    fun nothingIsRetriedWithoutACachedCopyOrAFailure() {
        assertEquals("error" to 1, load(listOf("error"), cached = false))
        assertEquals("image" to 1, load(listOf("image"), cached = true))
    }
}
