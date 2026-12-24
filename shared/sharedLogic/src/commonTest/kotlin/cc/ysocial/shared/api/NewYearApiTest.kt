package cc.ysocial.shared.api

import cc.ysocial.shared.contract.OwnRocket
import cc.ysocial.shared.contract.Rocket
import cc.ysocial.shared.contract.RocketColor
import cc.ysocial.shared.contract.RocketExplosion
import cc.ysocial.shared.contract.RocketLength
import cc.ysocial.shared.contract.RocketShape
import cc.ysocial.shared.contract.RocketTrail
import cc.ysocial.shared.contract.ShowRocket
import cc.ysocial.shared.network.ApiError
import cc.ysocial.shared.network.HttpClientFactory
import cc.ysocial.shared.network.RetryPolicy
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandler
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.coroutines.test.runTest

class NewYearApiTest {

    private val jsonHeaders = headersOf(HttpHeaders.ContentType, "application/json")
    private val rocket = Rocket(RocketLength.LONG, RocketShape.HAT, RocketColor.PINK, RocketTrail.STARS)
    private val rocketJson = """{"length":"long","shape":"hat","color":"pink","trail":"stars"}"""

    private fun api(handler: MockRequestHandler) = NewYearApi(
        HttpClientFactory.create("https://api.example.com", MockEngine(handler), RetryPolicy(baseDelayMs = 0)),
    )

    @Test
    fun saveSendsTheDesign() = runTest {
        val api = api { request ->
            assertEquals(HttpMethod.Put, request.method)
            assertEquals("https://api.example.com/api/new-year/rocket", request.url.toString())
            assertEquals(rocketJson, request.body.toByteArray().decodeToString())
            respond("""{"rocket":$rocketJson,"open":true,"invited":true}""", HttpStatusCode.OK, jsonHeaders)
        }
        assertEquals(OwnRocket(rocket, open = true, invited = true), api.save(rocket))
    }

    @Test
    fun aLockedRocketFails() = runTest {
        val api = api { respond("""{"error":"rocket_locked"}""", HttpStatusCode.Conflict, jsonHeaders) }
        assertEquals("rocket_locked", assertFailsWith<ApiError> { api.save(rocket) }.code)
    }

    @Test
    fun theShowDropsRocketsThisVersionCannotDraw() = runTest {
        val api = api {
            respond(
                """
                {"own":{"handle":"alice","rocket":$rocketJson,"explosion":"cat"},"others":[
                  {"handle":"bob","rocket":$rocketJson,"explosion":"heart"},
                  {"handle":"eve","rocket":$rocketJson,"explosion":"dragon"}
                ]}
                """,
                HttpStatusCode.OK,
                jsonHeaders,
            )
        }
        val show = api.show()
        assertEquals(ShowRocket("alice", rocket, RocketExplosion.CAT), show.own)
        assertEquals(listOf(ShowRocket("bob", rocket, RocketExplosion.HEART)), show.others)
    }
}
