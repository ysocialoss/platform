package cc.ysocial.shared.contract

import cc.ysocial.shared.api.Topic
import kotlinx.serialization.Serializable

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
    /** Lowercase, NFC normalized, without `#` (liek the server stores it) */
    val name: String,
    val posts: Int = 0,
)

/** Response of `GET /api/topics/:name`. */
@Serializable
data class TopicResponse(val topic: TopicSummary)
