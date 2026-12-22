package cc.ysocial.android.navigation

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue

internal class TabHistory(visited: List<BottomNavTab> = emptyList()) {
    private var visited by mutableStateOf(visited)

    fun visit(tab: BottomNavTab, root: BottomNavTab) {
        visited = if (tab == root) emptyList() else visited - tab + tab
    }

    fun previous(current: BottomNavTab, root: BottomNavTab, available: Collection<BottomNavTab>): BottomNavTab? =
        if (current == root) null else visited.lastOrNull { it != current && it in available } ?: root

    fun leave(tab: BottomNavTab) {
        visited = visited - tab
    }

    companion object {
        val Saver = listSaver<TabHistory, String>(
            save = { history -> history.visited.map { it.name } },
            restore = { names -> TabHistory(names.mapNotNull { name -> BottomNavTab.entries.find { it.name == name } }) },
        )
    }
}
