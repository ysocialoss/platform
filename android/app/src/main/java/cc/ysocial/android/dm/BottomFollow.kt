package cc.ysocial.android.dm

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import kotlinx.coroutines.flow.first

/** Keeps a reversed [list] on its newest item until the user scrolls away from it. */
internal class BottomFollow(private val list: LazyListState, state: MutableState<Boolean>, private val slack: Float) : NestedScrollConnection {
    private var following by state

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (consumed.y != 0f || available.y != 0f) following = followsAfter(consumed.y, following, atBottom())
        return Offset.Zero
    }

    /** Has to run before the list measures the new item, else it stays on the old one. */
    fun onNewest(own: Boolean) {
        if (own) following = true
        if (following && !list.canScrollBackward) list.requestScrollToItem(0)
    }

    suspend fun catchUp() {
        withFrameNanos {}
        snapshotFlow { list.isScrollInProgress }.first { !it }
        if (following && list.canScrollBackward) list.animateScrollToItem(0)
    }

    suspend fun show(index: Int, offset: Int) {
        following = false
        list.scrollToItem(index, offset)
        following = atBottom()
    }

    private fun atBottom() = list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset <= slack
}

internal fun followsAfter(scrolledUp: Float, following: Boolean, atBottom: Boolean): Boolean = atBottom || (following && scrolledUp <= 0f)
