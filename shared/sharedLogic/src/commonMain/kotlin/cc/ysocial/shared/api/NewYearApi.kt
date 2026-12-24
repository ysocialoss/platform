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

/** New Year's Eve: the rocket builder and the fireworks. Needs an approved account. */
class NewYearApi(private val client: HttpClient) {

    /** `GET /api/new-year/rocket` */
    suspend fun rocket(): OwnRocket = client.get("api/new-year/rocket").decode<OwnRocket>()

    /**
     * `PUT /api/new-year/rocket`; fails with `ApiError(409, "rocket_locked")` before December 27
     * and from 23:55 on New Year's Eve.
     */
    suspend fun save(rocket: Rocket): OwnRocket =
        client.put("api/new-year/rocket") {
            contentType(ContentType.Application.Json)
            setBody(rocket)
        }.decode<OwnRocket>()

    /** `POST /api/new-year/invite`: the invitation was answered, so it isn't shown again anywhere. */
    suspend fun answerInvite() {
        client.post("api/new-year/invite").decode<Invited>()
    }

    /** `GET /api/new-year/show`; fails with `ApiError(409, "new_year_show_closed")` before midnight. */
    suspend fun show(): NewYearShow = client.get("api/new-year/show").decode<NewYearShow>()

    @Serializable
    private data class Invited(val invited: Boolean = true)
}
