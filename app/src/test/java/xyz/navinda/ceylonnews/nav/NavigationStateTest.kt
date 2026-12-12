package xyz.navinda.ceylonnews.nav

import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationStateTest {
    private fun state(): NavigationState = NavigationState(
        TopLevelRoute.entries.associateWith { route -> NavBackStack<NavKey>(route.startKey) }
    )

    @Test
    fun `back from a tab root selects home`() {
        val state = state()
        state.select(TopLevelRoute.Saved)
        var exited = false

        state.popOrExit { exited = true }

        assertEquals(TopLevelRoute.Home, state.active)
        assertFalse(exited)
    }

    @Test
    fun `a non-home tab at its root is at the back edge`() {
        val state = state()
        state.select(TopLevelRoute.Settings)

        assertTrue(state.atRoot())

        state.push(ReadHistory)

        assertFalse(state.atRoot())
    }

    @Test
    fun `home is at the back edge only at its root`() {
        val state = state()

        assertTrue(state.atRoot())

        state.push(Article("231446"))

        assertFalse(state.atRoot())
    }

    @Test
    fun `back from home at its root leaves the app`() {
        val state = state()
        var exited = false

        state.popOrExit { exited = true }

        assertTrue(exited)
    }

    @Test
    fun `push then back returns to the tab root`() {
        val state = state()
        state.push(Article("231446"))

        assertTrue(state.pop())
        assertEquals(listOf<NavKey>(Home), state.current)
    }

    @Test
    fun `a pushed screen has no active tab`() {
        val state = state()
        state.push(Article("231446"))

        assertNull(state.activeTabIndex())
    }

    @Test
    fun `a deep tab selects and a deep article pushes onto the active tab`() {
        val state = state()
        state.select(TopLevelRoute.Saved)

        state.openDeepLink(DeepLink.Tab(TopLevelRoute.Search))

        assertEquals(TopLevelRoute.Search, state.active)

        state.push(Article("old-1"))
        state.openDeepLink(DeepLink.Tab(TopLevelRoute.Search))
        assertEquals(1, state.stack(TopLevelRoute.Search).size)

        state.openDeepLink(DeepLink.Article("deep-1"))

        assertTrue(state.pop())
        assertEquals(TopLevelRoute.Search, state.active)
    }

    @Test
    fun `reset returns every stack to its own root`() {
        val state = state()
        state.select(TopLevelRoute.Search)
        state.push(Article("1"))
        state.select(TopLevelRoute.Saved)
        state.push(Article("2"))

        state.resetToHome()

        assertEquals(TopLevelRoute.Home, state.active)
        TopLevelRoute.entries.forEach { route ->
            assertEquals(listOf(route.startKey), state.stack(route).toList())
        }
    }

    @Test
    fun `selecting a tab keeps that tab's stack`() {
        val state = state()
        state.push(Article("1"))
        state.select(TopLevelRoute.Search)

        assertEquals(TopLevelRoute.Search, state.active)
        assertEquals(listOf<NavKey>(Home, Article("1")), state.stack(TopLevelRoute.Home).toList())
    }

    @Test
    fun `re-selecting the active tab returns it to its root`() {
        val state = state()
        state.push(Article("1"))

        state.select(TopLevelRoute.Home)

        assertEquals(listOf<NavKey>(Home), state.stack(TopLevelRoute.Home).toList())
    }

    @Test
    fun `selectRoot clears the target stack from another tab`() {
        val state = state()
        state.push(Article("1"))
        state.select(TopLevelRoute.Saved)

        state.selectRoot(TopLevelRoute.Home)

        assertEquals(TopLevelRoute.Home, state.active)
        assertEquals(listOf<NavKey>(Home), state.stack(TopLevelRoute.Home).toList())
    }

    @Test
    fun `re-selecting the active tab asks it to scroll to the top`() {
        val state = state()
        state.push(Article("1"))

        state.select(TopLevelRoute.Home)

        assertEquals(listOf<NavKey>(Home), state.stack(TopLevelRoute.Home).toList())
        assertEquals(1, state.scrollRequests.value[TopLevelRoute.Home])
    }

    @Test
    fun `selecting another tab asks for no scroll`() {
        val state = state()

        state.select(TopLevelRoute.Search)

        assertEquals(emptyMap<TopLevelRoute, Int>(), state.scrollRequests.value)
    }

    @Test
    fun `re-selecting twice asks twice`() {
        val state = state()
        state.select(TopLevelRoute.Home)

        state.select(TopLevelRoute.Home)

        assertEquals(2, state.scrollRequests.value[TopLevelRoute.Home])
    }

    @Test
    fun `pushing the open source feed again keeps one entry`() {
        val state = state()
        state.push(SourceFeed("daily-news", "Daily News"))

        state.pushDistinct(SourceFeed("daily-news", "Daily News"))

        assertEquals(
            listOf<NavKey>(Home, SourceFeed("daily-news", "Daily News")),
            state.stack(TopLevelRoute.Home).toList()
        )
    }

    @Test
    fun `a source feed keeps the language it was opened with`() {
        val state = state()

        state.pushDistinct(SourceFeed("thinakkural", "Thinakkural", "ta"))

        assertEquals(
            SourceFeed("thinakkural", "Thinakkural", "ta"),
            state.current.lastOrNull()
        )
    }

    @Test
    fun `a repeated article deep link keeps one entry`() {
        val state = state()

        state.openDeepLink(DeepLink.Article("deep-1"))
        state.openDeepLink(DeepLink.Article("deep-1"))

        assertEquals(
            listOf<NavKey>(Home, Article("deep-1")),
            state.stack(TopLevelRoute.Home).toList()
        )
    }

    @Test
    fun `a home deep link asks the front page to show its top`() {
        val state = state()
        state.select(TopLevelRoute.Saved)

        state.openDeepLink(DeepLink.Tab(TopLevelRoute.Home))

        assertEquals(TopLevelRoute.Home, state.active)
        assertEquals(1, state.scrollRequests.value[TopLevelRoute.Home])
    }

    @Test
    fun `pushing another source feed stacks it`() {
        val state = state()
        state.push(SourceFeed("daily-news", "Daily News"))

        state.pushDistinct(SourceFeed("the-island", "The Island"))

        assertEquals(
            listOf<NavKey>(
                Home,
                SourceFeed("daily-news", "Daily News"),
                SourceFeed("the-island", "The Island")
            ),
            state.stack(TopLevelRoute.Home).toList()
        )
    }
}
