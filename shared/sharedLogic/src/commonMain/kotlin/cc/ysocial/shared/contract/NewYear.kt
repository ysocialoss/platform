package cc.ysocial.shared.contract

import cc.ysocial.shared.contract.serialization.LenientListSerializer
import cc.ysocial.shared.contract.serialization.OrNullSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class NewYear(
    val active: Boolean = false,
    val builder: Boolean = false,
    val countdownFrom: String,
    val midnight: String,
    val until: String,
)

@Serializable
enum class RocketLength { @SerialName("short") SHORT, @SerialName("medium") MEDIUM, @SerialName("long") LONG }

@Serializable
enum class RocketShape { @SerialName("classic") CLASSIC, @SerialName("hat") HAT, @SerialName("bottle") BOTTLE, @SerialName("bulb") BULB }

@Serializable
enum class RocketColor {
    @SerialName("gold") GOLD,
    @SerialName("green") GREEN,
    @SerialName("coral") CORAL,
    @SerialName("pink") PINK,
    @SerialName("white") WHITE,
    @SerialName("forest") FOREST,
}

@Serializable
enum class RocketTrail { @SerialName("sparks") SPARKS, @SerialName("ribbon") RIBBON, @SerialName("stars") STARS, @SerialName("bubbles") BUBBLES }

@Serializable
enum class RocketExplosion { @SerialName("burst") BURST, @SerialName("willow") WILLOW, @SerialName("heart") HEART, @SerialName("cat") CAT }

@Serializable
data class Rocket(val length: RocketLength, val shape: RocketShape, val color: RocketColor, val trail: RocketTrail)

@Serializable
data class OwnRocket(
    @Serializable(with = RocketOrNullSerializer::class) val rocket: Rocket? = null,
    val open: Boolean = false,
    val invited: Boolean = true,
)

@Serializable
data class ShowRocket(val handle: String, val rocket: Rocket, val explosion: RocketExplosion)

@Serializable
data class NewYearShow(
    val own: ShowRocket,
    @Serializable(with = ShowRocketListSerializer::class) val others: List<ShowRocket> = emptyList(),
)

internal object RocketOrNullSerializer : OrNullSerializer<Rocket>(Rocket.serializer())
internal object ShowRocketListSerializer : LenientListSerializer<ShowRocket>(ShowRocket.serializer())
