package cc.ysocial.android.post

import cc.ysocial.android.post.composer.OutgoingPost
import cc.ysocial.android.post.composer.Restorable
import cc.ysocial.shared.api.PostInput
import cc.ysocial.shared.api.PostsApi
import cc.ysocial.shared.network.ApiError
import io.ktor.client.HttpClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class ReplyErrorTest {
    private val failure = ApiError(503, "unavailable")
    private val author = PostAuthor("Someone", "someone")
    private val post = Post(id = "first", author = author, text = "Hello", createdAt = 0)
    private val outgoing = OutgoingPost(
        input = PostInput("A reply"),
        attachments = PostAttachments(),
        restore = Restorable("A reply", null, null, null, emptyList(), null, null, null),
        draftId = null,
    )
    private val toasts = mutableListOf<ApiError>()
    private val interactions = PostInteractions(
        api = PostsApi(HttpClient(), seenAt = { throw failure }),
        scope = CoroutineScope(Dispatchers.Unconfined),
        signedIn = { true },
        viewer = { author },
    ).apply { onError = { toasts += it } }

    @Test
    fun `a failed reply shows its error only in its own thread`() {
        interactions.sendReply("first", post, outgoing) { true }
        assertSame(failure, interactions.replyError("first"))
        assertNull(interactions.replyError("second"))
        assertEquals(emptyList<ApiError>(), toasts)
    }

    @Test
    fun `closing another thread keeps the error`() {
        interactions.sendReply("first", post, outgoing) { true }
        interactions.clearReplyError("second")
        assertSame(failure, interactions.replyError("first"))
    }

    @Test
    fun `a failure nobody can see becomes a toast and stays for later`() {
        interactions.sendReply("first", post, outgoing) { false }
        assertEquals(listOf(failure), toasts)
        assertSame(failure, interactions.replyError("first"))
    }
}
