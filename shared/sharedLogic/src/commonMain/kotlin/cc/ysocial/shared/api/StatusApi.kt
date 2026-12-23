package cc.ysocial.shared.api

import cc.ysocial.shared.contract.ServiceStatus
import cc.ysocial.shared.network.AcceptedStatuses
import cc.ysocial.shared.network.ApiError
import cc.ysocial.shared.network.decode
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.retry
import io.ktor.client.request.get
import io.ktor.http.HttpStatusCode
import io.ktor.http.isSuccess
import kotlin.coroutines.cancellation.CancellationException

/** The public service status, e.g. for a "something is down" banner or an uptime check. */
class StatusApi(private val client: HttpClient) {

    /**
     * `GET /api/status`: the overall [ServiceStatus.status] and each dependency's state. Works
     * signed out. While the service is down the server answers 503 with the status, which is
     * returned like any other ([ServiceStatus.isUnavailable]) instead of thrown, and not retried
     * so the answer comes right away. Throws [ApiError] when the server can't be reached or
     * answers with anything else, e.g. a proxy's 503 page.
     */
    suspend fun status(): ServiceStatus {
        val response = client.get(PATH) {
            attributes.put(AcceptedStatuses, setOf(HttpStatusCode.ServiceUnavailable.value))
            retry { noRetry() }
        }
        if (response.status.isSuccess()) return response.decode<ServiceStatus>()
        return try {
            response.body<ServiceStatus>()
        } catch (cause: CancellationException) {
            throw cause
        } catch (cause: Exception) {
            throw ApiError(response.status.value, ApiError.UNEXPECTED_RESPONSE, "GET /$PATH", cause)
        }
    }

    private companion object {
        const val PATH = "api/status"
    }
}
