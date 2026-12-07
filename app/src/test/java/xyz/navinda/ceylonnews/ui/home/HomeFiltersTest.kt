package xyz.navinda.ceylonnews.ui.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import xyz.navinda.ceylonnews.ui.common.HomeFilters
import xyz.navinda.ceylonnews.ui.common.SourcePill
import xyz.navinda.ceylonnews.ui.common.feed.CnPullToRefresh
import xyz.navinda.ceylonnews.ui.common.feed.FEATURED_AUTO_ADVANCE_MILLIS
import xyz.navinda.ceylonnews.ui.common.feed.FeaturedCarousel
import xyz.navinda.ceylonnews.ui.common.feed.FeedCard
import xyz.navinda.ceylonnews.ui.common.feed.FeedEmptyState
import xyz.navinda.ceylonnews.ui.common.feed.FeedRow
import xyz.navinda.ceylonnews.ui.common.feed.FeedSections
import xyz.navinda.ceylonnews.ui.common.feed.HomeError
import xyz.navinda.ceylonnews.ui.common.feed.HomeFooter
import xyz.navinda.ceylonnews.ui.common.feed.HomeSkeleton
import xyz.navinda.ceylonnews.ui.common.feed.NoSourcesSelected
import xyz.navinda.ceylonnews.ui.common.feed.SourcePillsRow
import xyz.navinda.ceylonnews.ui.common.feed.cardRecipe
import xyz.navinda.ceylonnews.ui.common.feed.homeFeedRows
import xyz.navinda.ceylonnews.ui.common.feed.sourceFeedRows
import xyz.navinda.ceylonnews.ui.common.feed.splitFeedItems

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
    fun `a tap from an explicitly empty selection keeps only that source`() {
        assertEquals(setOf("bbc"), HomeFilters.toggle(emptySet(), sources, "bbc"))
    }
}
