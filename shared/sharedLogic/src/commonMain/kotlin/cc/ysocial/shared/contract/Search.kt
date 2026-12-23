package cc.ysocial.shared.contract

import cc.ysocial.shared.api.Topic
import kotlinx.serialization.Serializable

/** Someone found by a search. */
@Serializable
data class SearchUser(
    val id: String,
    val handle: String,
    val displayName: String,
    val avatarUrl: String? = null,
    @Serializable(with = PaintOrNullSerializer::class)
    val paint: Paint? = null,
    @Serializable(with = EveStarOrNullSerializer::class)
    val eveStar: EveStar? = null,
    val bio: String = "",
    val followerCount: Int = 0,
) {
    fun toUser(): User = User(id, handle, displayName, avatarUrl, paint, eveStar)
}

/**
 * Response of `GET /api/search` without a type: the best few people and topics for a search, and
 * whether there are more of each.
 */
@Serializable
data class SearchOverview(
    val users: List<SearchUser> = emptyList(),
    val topics: List<Topic> = emptyList(),
    val moreUsers: Boolean = false,
    val moreTopics: Boolean = false,
)

/** Response of `GET /api/search?type=users`. [nextCursor] is `null` on the last page. */
@Serializable
data class SearchUsersPage(val users: List<SearchUser> = emptyList(), val nextCursor: String? = null)

/** Response of `GET /api/search?type=topics`. [nextCursor] is `null` on the last page. */
@Serializable
data class SearchTopicsPage(val topics: List<Topic> = emptyList(), val nextCursor: String? = null)
