package xyz.navinda.ceylonnews.ui.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.data.model.ArticleEntity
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

class NewStoriesTrackerTest {
    @Test
    fun `a refresh at the top moves the baseline without counting`() {
        val tracker = NewStoriesTracker()

        tracker.onSnapshot(listOf(article("1")), firstVisibleIndex = 0)
        tracker.onSnapshot(listOf(article("2"), article("1")), firstVisibleIndex = 0)

        assertEquals(0, tracker.count)
        assertFalse(tracker.visible)
    }

    @Test
    fun `rows inserted above the remembered top are counted`() {
        val tracker = NewStoriesTracker()
        tracker.onSnapshot(listOf(article("3"), article("2"), article("1")), firstVisibleIndex = 0)
        tracker.onSnapshot(listOf(article("3"), article("2"), article("1")), firstVisibleIndex = 2)

        tracker.onSnapshot(
            listOf(article("5"), article("4"), article("3"), article("2"), article("1")),
            firstVisibleIndex = 2
        )

        assertEquals(2, tracker.count)
        assertTrue(tracker.visible)
    }

    @Test
    fun `a scroll that adds nothing keeps the current count`() {
        val tracker = NewStoriesTracker()
        tracker.onSnapshot(listOf(article("3"), article("2"), article("1")), firstVisibleIndex = 0)
        tracker.onSnapshot(
            listOf(article("5"), article("4"), article("3"), article("2"), article("1")),
            firstVisibleIndex = 1
        )
        assertEquals(2, tracker.count)

        tracker.onSnapshot(
            listOf(article("5"), article("4"), article("3"), article("2"), article("1")),
            firstVisibleIndex = 3
        )

        assertEquals(2, tracker.count)
    }

    @Test
    fun `a baseline that scrolled out of the loaded page counts nothing`() {
        val tracker = NewStoriesTracker()
        tracker.onSnapshot(listOf(article("3"), article("2"), article("1")), firstVisibleIndex = 0)
        tracker.onSnapshot(listOf(article("3"), article("2"), article("1")), firstVisibleIndex = 2)

        tracker.onSnapshot(listOf(article("9"), article("8")), firstVisibleIndex = 1)

        assertEquals(0, tracker.count)
    }

    @Test
    fun `clear hides the count`() {
        val tracker = NewStoriesTracker()
        tracker.onSnapshot(listOf(article("3"), article("2"), article("1")), firstVisibleIndex = 0)
        tracker.onSnapshot(
            listOf(article("4"), article("3"), article("2"), article("1")),
            firstVisibleIndex = 2
        )
        assertTrue(tracker.visible)

        tracker.clear()

        assertEquals(0, tracker.count)
        assertFalse(tracker.visible)
    }

    @Test
    fun `returning to the top clears new rows counted while away`() {
        val tracker = NewStoriesTracker()
        tracker.onSnapshot(listOf(article("3"), article("2"), article("1")), firstVisibleIndex = 0)
        tracker.onSnapshot(
            listOf(article("5"), article("4"), article("3"), article("2"), article("1")),
            firstVisibleIndex = 2
        )
        assertEquals(2, tracker.count)

        tracker.onSnapshot(
            listOf(article("5"), article("4"), article("3"), article("2"), article("1")),
            firstVisibleIndex = 0
        )

        assertEquals(0, tracker.count)
        assertFalse(tracker.visible)
    }

    private fun article(id: String) = ArticleEntity(
        id = id,
        sourceId = "source",
        sourceName = "Source",
        title = "Story $id",
        url = "https://example.test/$id",
        language = "en",
        ingestedAt = 1_700_000_000_000,
        excerpt = null,
        imageUrl = null,
        imageWidth = null,
        imageHeight = null,
        fetchedAt = 1_700_000_000_000
    )

    private fun NewStoriesTracker.onSnapshot(
        items: List<ArticleEntity>,
        firstVisibleIndex: Int
    ) {
        onSnapshot(
            items.firstOrNull()?.id,
            firstVisibleIndex,
            indexOfId = { id -> items.indexOfFirst { it.id == id } }
        )
    }
}
