package cc.ysocial.shared.api

import cc.ysocial.shared.network.ApiError
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest

/** An error leaving a flow crashes a Swift app, so these streams must end normally instead. */
class SwiftStreamsTest {
    private val denied = ApiError(401, "unauthorized")

    @Test
    fun dmStreamReportsTheErrorAndEnds() = runTest {
        val events = flow {
            emit(DmEvent.Ready)
            throw denied
        }.endOnDmError().toList()

        assertEquals(listOf(DmEvent.Ready, DmEvent.Disconnected(denied)), events)
    }

    @Test
    fun liveStreamUnwrapsTheErrorAndEnds() = runTest {
        val events = flow {
            emit(LiveEvent.Connected)
            emit(LiveEvent.Disconnected(IllegalStateException("wrapped by Ktor", denied)))
            throw denied
        }.endOnLiveError().toList()

        assertEquals(2, events.size)
        assertSame(denied, (events.last() as LiveEvent.Disconnected).cause)
    }
}
