package cc.ysocial.shared.api

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

/**
 * [DmSocket.events] for Swift. When the account may not connect (401 or 403), the stream sends
 * [DmEvent.Disconnected] with the `ApiError` and ends, instead of failing.
 */
fun DmSocket.stream(): Flow<DmEvent> = events().endOnDmError()

/**
 * [AuthApi.approvalEvents] for Swift. When the session ended (401 or 403), the stream sends
 * [LiveEvent.Disconnected] with the `ApiError` and ends, instead of failing.
 */
fun AuthApi.approvalStream(): Flow<LiveEvent> = approvalEvents().endOnLiveError()

internal fun Flow<DmEvent>.endOnDmError(): Flow<DmEvent> =
    catch { error -> emit(DmEvent.Disconnected(error)) }

/** The flow already sent [LiveEvent.Disconnected] before failing, so the error itself is dropped. */
internal fun Flow<LiveEvent>.endOnLiveError(): Flow<LiveEvent> =
    map { event ->
        // Ktor may wrap the ApiError; Swift should find it directly.
        if (event is LiveEvent.Disconnected) LiveEvent.Disconnected(event.cause?.apiError() ?: event.cause) else event
    }.catch { }
