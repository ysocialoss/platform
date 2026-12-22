package cc.ysocial.android.navigation

import cc.ysocial.android.navigation.BottomNavTab.Activity
import cc.ysocial.android.navigation.BottomNavTab.Home
import cc.ysocial.android.navigation.BottomNavTab.Messages
import cc.ysocial.android.navigation.BottomNavTab.Profile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TabHistoryTest {
    private val tabs = BottomNavTab.Default

    private fun historyOf(vararg visited: BottomNavTab) = TabHistory().apply { visited.forEach { visit(it, Home) } }

    private fun TabHistory.walkBack(from: BottomNavTab): List<BottomNavTab> = buildList {
        var current = from
        while (true) {
            val target = previous(current, Home, tabs) ?: break
            leave(current)
            visit(target, Home)
            add(target)
            current = target
        }
    }

    @Test
    fun `back goes through the visited tabs and ends at home`() {
        assertEquals(listOf(Activity, Messages, Home), historyOf(Home, Messages, Activity, Profile).walkBack(Profile))
    }

    @Test
    fun `a tab visited twice is only returned to once`() {
        assertEquals(listOf(Activity, Home), historyOf(Home, Messages, Activity, Messages).walkBack(Messages))
    }

    @Test
    fun `back leaves the app from home`() {
        assertNull(historyOf(Home, Messages, Home).previous(Home, Home, tabs))
    }

    @Test
    fun `home starts the history over`() {
        assertEquals(listOf(Home), historyOf(Messages, Home, Profile).walkBack(Profile))
    }

    @Test
    fun `tabs that are gone are skipped`() {
        assertEquals(Home, historyOf(Messages, Profile).previous(Profile, Home, listOf(Home, Profile)))
    }
}
