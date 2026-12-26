package cc.ysocial.shared.contract

import kotlinx.serialization.Serializable

/** A topic and how many posts use it. [name] is lowercase, without `#`. */
@Serializable
data class Topic(val name: String, val count: Int)

/**
 * Response of `GET /api/topics` without a prefix: the most used topics of the last [windowHours]
 * hours, most used first (at most three).
 */
@Serializable
data class TrendingTopics(
    val topics: List<Topic> = emptyList(),
    val windowHours: Int = 24,
)

/** A topic and how many visible posts and replies use it */
@Serializable
data class TopicSummary(
    /** Lowercase, NFC normalized, without `#` (like the server stores it) */
    val name: String,
    val posts: Int = 0,
)

/** Response of `GET /api/topics/:name`. */
@Serializable
data class TopicResponse(val topic: TopicSummary)
