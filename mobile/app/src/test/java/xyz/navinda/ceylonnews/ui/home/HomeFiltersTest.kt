package xyz.navinda.ceylonnews.ui.home

import org.junit.Assert.assertEquals
import org.junit.Test

class HomeFiltersTest {
    @Test
    fun `pruning while sources are unavailable preserves selected ids`() {
        val selected = setOf("bbc")

        assertEquals(selected, HomeFilters.prune(selected, emptyList()))
    }
}
