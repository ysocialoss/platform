package cc.ysocial.android.support

import cc.ysocial.shared.contract.LegalCategory
import cc.ysocial.shared.contract.ReportReason
import cc.ysocial.shared.network.decode
import io.ktor.client.HttpClient
import io.ktor.client.plugins.timeout
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

data class PublicReportReceipt(val reference: String, val statusToken: String)

class SupportApi(private val client: HttpClient) {

    suspend fun report(
        url: String,
        reason: ReportReason,
        details: String,
        legalGround: LegalCategory?,
        name: String,
        email: String,
    ): PublicReportReceipt {
        val body = buildJsonObject {
            put("url", url.trim())
            put("reason", Json.encodeToJsonElement(ReportReason.serializer(), reason))
            put("details", details.trim())
            put("goodFaith", true)
            if (reason == ReportReason.Illegal && legalGround != null) {
                put("legalGround", Json.encodeToJsonElement(LegalCategory.serializer(), legalGround))
            }
            if (name.isNotBlank()) put("name", name.trim())
            if (email.isNotBlank()) put("email", email.trim())
        }
        val result = client.post("api/reports/public") {
            contentType(ContentType.Application.Json)
            setBody(body)
            timeout { requestTimeoutMillis = 15_000 }
        }.decode<JsonObject>()
        return PublicReportReceipt(
            reference = result.getValue("reference").jsonPrimitive.content,
            statusToken = result.getValue("statusToken").jsonPrimitive.content,
        )
    }

    suspend fun contact(message: String, name: String, email: String) {
        client.post("api/contact") {
            contentType(ContentType.Application.Json)
            setBody(
                buildJsonObject {
                    put("message", message.trim())
                    if (name.isNotBlank()) put("name", name.trim())
                    if (email.isNotBlank()) put("email", email.trim())
                },
            )
            timeout { requestTimeoutMillis = 15_000 }
        }
    }

    companion object {
        const val CONTACT_MIN = 10
        const val CONTACT_MAX = 2000
    }
}
