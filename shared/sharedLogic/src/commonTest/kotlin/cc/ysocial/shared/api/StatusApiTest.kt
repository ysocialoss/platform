package cc.ysocial.shared.api

import cc.ysocial.shared.contract.ServiceStatus
import cc.ysocial.shared.network.ApiError
import cc.ysocial.shared.network.HttpClientFactory
import cc.ysocial.shared.network.RetryPolicy
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandler
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class StatusApiTest {

    private val jsonHeaders = headersOf(HttpHeaders.ContentType, "application/json")

    private fun api(handler: MockRequestHandler) = StatusApi(
        HttpClientFactory.create("https://api.example.com", MockEngine(handler), RetryPolicy(baseDelayMs = 0)),
    )

    @Test
    fun okStatusListsItsComponents() = runTest {
        val status = api { request ->
            assertEquals(HttpMethod.Get, request.method)
            assertEquals("https://api.example.com/api/status", request.url.toString())
            respond(
                """{"status":"ok","components":{"database":"ok","r2":"ok","klipy":"ok","cns":"ok"}}""",
                HttpStatusCode.OK, jsonHeaders,
            )
        }.status()
        assertTrue(status.isOk)
        assertEquals(mapOf("database" to "ok", "r2" to "ok", "klipy" to "ok", "cns" to "ok"), status.components)
        assertEquals(emptyList(), status.failingComponents)
    }

    @Test
    fun degradedNamesTheFailingComponents() = runTest {
        val status = api {
            respond(
                """{"status":"degraded","components":{"database":"ok","r2":"unavailable","klipy":"rate_limited","cns":"ok"}}""",
                HttpStatusCode.OK, jsonHeaders,
            )
        }.status()
        assertTrue(status.isDegraded)
        assertFalse(status.isOk)
        assertEquals(listOf("r2", "klipy"), status.failingComponents)
        assertEquals(ServiceStatus.RATE_LIMITED, status.components["klipy"])
    }

    @Test
    fun unavailableIsReadFromThe503BodyWithoutRetrying() = runTest {
        var calls = 0
        val status = api {
            calls++
            respond(
                """{"status":"unavailable","components":{"database":"unavailable","r2":"ok","klipy":"ok","cns":"ok"}}""",
                HttpStatusCode.ServiceUnavailable, jsonHeaders,
            )
        }.status()
        assertEquals(1, calls)
        assertTrue(status.isUnavailable)
        assertEquals(listOf("database"), status.failingComponents)
    }

    @Test
    fun unknownComponentsAndStatesStillDecode() = runTest {
        val status = api {
            respond(
                """{"status":"maintenance","components":{"search":"warming_up"},"since":"later"}""",
                HttpStatusCode.OK, jsonHeaders,
            )
        }.status()
        assertEquals("maintenance", status.status)
        assertFalse(status.isOk || status.isDegraded || status.isUnavailable)
        assertEquals(listOf("search"), status.failingComponents)
    }

    @Test
    fun otherFailuresStillThrow() = runTest {
        val error = assertFailsWith<ApiError> {
            api { respond("""{"error":"rate_limited"}""", HttpStatusCode.TooManyRequests, jsonHeaders) }.status()
        }
        assertEquals(429, error.status)
        assertEquals("rate_limited", error.code)

        // A 503 without the status body (e.g. from a proxy) is a contract violation, not a status.
        val broken = assertFailsWith<ApiError> {
            api { respond("<html>busy</html>", HttpStatusCode.ServiceUnavailable) }.status()
        }
        assertEquals(503, broken.status)
    }
}
