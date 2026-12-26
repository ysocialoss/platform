package cc.ysocial.shared.api

import cc.ysocial.shared.contract.NewYearShow
import cc.ysocial.shared.contract.OwnRocket
import cc.ysocial.shared.contract.Rocket
import cc.ysocial.shared.network.decode
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.serialization.Serializable

class NewYearApi(private val client: HttpClient) {

    suspend fun rocket(): OwnRocket = client.get("api/new-year/rocket").decode<OwnRocket>()

    suspend fun save(rocket: Rocket): OwnRocket =
        client.put("api/new-year/rocket") {
            contentType(ContentType.Application.Json)
            setBody(rocket)
        }.decode<OwnRocket>()

    suspend fun answerInvite() {
        client.post("api/new-year/invite").decode<Invited>()
    }

    suspend fun show(): NewYearShow = client.get("api/new-year/show").decode<NewYearShow>()

    @Serializable
    private data class Invited(val invited: Boolean = true)
}
