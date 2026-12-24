package cc.ysocial.shared.contract

import cc.ysocial.shared.contract.serialization.LenientListSerializer
import cc.ysocial.shared.contract.serialization.OrNullSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** New Year's Eve, by the server's clock. Times are ISO 8601. */
@Serializable
data class NewYear(
    /** December 31 and January 1: the logo changes and likes throw confetti. */
    val active: Boolean = false,
    /** While rockets can be built and changed. */
    val builder: Boolean = false,
    val countdownFrom: String,
    val midnight: String,
    /** When the season is over, and with it the show. */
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

/** Picked by the server when a rocket is first saved. */
@Serializable
enum class RocketExplosion { @SerialName("burst") BURST, @SerialName("willow") WILLOW, @SerialName("heart") HEART, @SerialName("cat") CAT }

@Serializable
data class Rocket(val length: RocketLength, val shape: RocketShape, val color: RocketColor, val trail: RocketTrail)

/** The viewer's own rocket. How it explodes stays a secret until midnight. */
@Serializable
data class OwnRocket(
    @Serializable(with = RocketOrNullSerializer::class) val rocket: Rocket? = null,
    /** Whether it can still be built or changed. */
    val open: Boolean = false,
    /** Whether they already answered the invitation to build one. */
    val invited: Boolean = true,
)

@Serializable
data class ShowRocket(val handle: String, val rocket: Rocket, val explosion: RocketExplosion)

/** The rockets of the viewer's fireworks. */
@Serializable
data class NewYearShow(
    val own: ShowRocket,
    @Serializable(with = ShowRocketListSerializer::class) val others: List<ShowRocket> = emptyList(),
)

internal object RocketOrNullSerializer : OrNullSerializer<Rocket>(Rocket.serializer())
internal object ShowRocketListSerializer : LenientListSerializer<ShowRocket>(ShowRocket.serializer())
