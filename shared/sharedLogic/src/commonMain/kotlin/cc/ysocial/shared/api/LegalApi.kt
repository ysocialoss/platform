package cc.ysocial.shared.api

import cc.ysocial.shared.contract.Operator
import cc.ysocial.shared.contract.Terms
import cc.ysocial.shared.network.decode
import io.ktor.client.HttpClient
import io.ktor.client.plugins.retry
import io.ktor.client.plugins.timeout
import io.ktor.client.request.get

/** Who runs the server and the terms of use. Works signed out. */
class LegalApi(private val client: HttpClient) {

    /** `GET /api/legal/operator`. Fails with `ApiError(503, "operator_not_configured")` when the server doesn't say. */
    suspend fun operator(): Operator =
        client.get("api/legal/operator") {
            // A server without operator details answers 503 for good.
            retry { noRetry() }
            timeout { requestTimeoutMillis = 10_000 }
        }.decode()

    /** `GET /api/legal/terms`: the current version, its clauses and the legal categories of reports. */
    suspend fun terms(): Terms = client.get("api/legal/terms").decode()
}
