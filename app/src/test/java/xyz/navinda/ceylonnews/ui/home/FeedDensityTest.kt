package xyz.navinda.ceylonnews.ui.home

import org.junit.Assert.assertEquals
import org.junit.Test
import xyz.navinda.ceylonnews.data.model.CardRecipe
import xyz.navinda.ceylonnews.data.model.FeedDensity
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

/**
 * The density contract: comfortable leads with a hero then standards, compact
 * renders every row compact.
 */
class FeedDensityTest {
    @Test
    fun `comfortable leads with hero then standards`() {
        assertEquals(CardRecipe.Hero, cardRecipe(FeedDensity.Comfortable, 0))
        assertEquals(CardRecipe.Standard, cardRecipe(FeedDensity.Comfortable, 1))
        assertEquals(CardRecipe.Standard, cardRecipe(FeedDensity.Comfortable, 3))
        assertEquals(CardRecipe.Compact, cardRecipe(FeedDensity.Comfortable, 4))
        assertEquals(CardRecipe.Compact, cardRecipe(FeedDensity.Comfortable, 40))
    }

    @Test
    fun `compact renders every row compact`() {
        assertEquals(CardRecipe.Compact, cardRecipe(FeedDensity.Compact, 0))
        assertEquals(CardRecipe.Compact, cardRecipe(FeedDensity.Compact, 1))
        assertEquals(CardRecipe.Compact, cardRecipe(FeedDensity.Compact, 40))
    }
}
