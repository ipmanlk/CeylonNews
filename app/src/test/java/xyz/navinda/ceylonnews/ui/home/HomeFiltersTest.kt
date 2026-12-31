package xyz.navinda.ceylonnews.ui.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import xyz.navinda.ceylonnews.ui.common.HomeFilters
import xyz.navinda.ceylonnews.ui.common.SourcePill

class HomeFiltersTest {
    private val sources = listOf(
        SourcePill("ada", "Ada"),
        SourcePill("bbc", "BBC"),
        SourcePill("derana", "Derana")
    )

    @Test
    fun `pruning while sources are unavailable preserves selected ids`() {
        val selected = setOf("bbc")

        assertEquals(selected, HomeFilters.prune(selected, emptyList()))
    }

    @Test
    fun `home selector shows all configured sources or the configured subset`() {
        assertEquals(sources, HomeFilters.visibleSources(sources, null))
        assertEquals(
            listOf(sources[1], sources[2]),
            HomeFilters.visibleSources(sources, setOf("bbc", "derana"))
        )
    }

    @Test
    fun `All uses configured sources without expanding them`() {
        val configured = setOf("bbc", "derana")

        assertEquals(configured, HomeFilters.effectiveFeedSources(configured, null))
        assertEquals(setOf("bbc"), HomeFilters.effectiveFeedSources(configured, setOf("bbc")))
        assertEquals(setOf("ada"), HomeFilters.effectiveFeedSources(null, setOf("ada")))
    }

    @Test
    fun `the first tap selects only the tapped source`() {
        assertEquals(setOf("ada"), HomeFilters.toggle(null, sources, "ada"))
    }

    @Test
    fun `later taps add and remove sources`() {
        val withAda = HomeFilters.toggle(setOf("ada"), sources, "bbc")
        assertEquals(setOf("ada", "bbc"), withAda)

        assertEquals(setOf("bbc"), HomeFilters.toggle(withAda, sources, "ada"))
    }

    @Test
    fun `selecting the last missing source returns to All`() {
        assertNull(HomeFilters.toggle(setOf("ada", "bbc"), sources, "derana"))
    }

    @Test
    fun `deselecting the last chosen source returns to All`() {
        assertNull(HomeFilters.toggle(setOf("bbc"), sources, "bbc"))
    }

    @Test
    fun `an empty selection is normalized to All`() {
        assertNull(HomeFilters.normalize(emptySet()))
        assertEquals(setOf("bbc"), HomeFilters.normalize(setOf("bbc")))
    }

    @Test
    fun `a tap from an explicitly empty selection keeps only that source`() {
        assertEquals(setOf("bbc"), HomeFilters.toggle(emptySet(), sources, "bbc"))
    }
}
