package xyz.navinda.ceylonnews.ui.home

import org.junit.Assert.assertEquals
import org.junit.Test
import xyz.navinda.ceylonnews.data.model.ArticleEntity
import xyz.navinda.ceylonnews.data.model.FeedItem
import xyz.navinda.ceylonnews.data.model.ResumeEntry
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
 * The feed row list is the single source the LazyColumn and the scroll restore
 * share, so its key sequence must match the rows the screen composes.
 */
class FeedRowsTest {
    @Test
    fun `home rows run pills through footer with story indices`() {
        val stories = (1..9).map { item(it.toString()) }
        val rows = homeFeedRows(
            items = stories,
            resume = null,
            showAllRead = false,
            includeCarousel = true
        )

        assertEquals(
            listOf(
                "pills", "featured-carousel", "5", "6", "7", "8",
                "more-stories", "9", "footer"
            ),
            rows.map { it.key }
        )
        assertEquals(
            listOf(true, true, true, true, false),
            rows.filterIsInstance<FeedRow.Story>().map { it.featured }
        )
        assertEquals(
            listOf(4, 5, 6, 7, 8),
            rows.filterIsInstance<FeedRow.Story>().map { it.snapshotIndex }
        )
    }

    @Test
    fun `resume and all-read slots sit between pills and the stories`() {
        val rows = homeFeedRows(
            items = listOf(item("1")),
            resume = ResumeEntry(item("9").article, scroll = 0.4f),
            showAllRead = true,
            includeCarousel = false
        )

        assertEquals(
            listOf("pills", "resume", "all-read", "1", "more-stories", "footer"),
            rows.map { it.key }
        )
        assertEquals(
            rows.map { it.key },
            homeFeedRows(
                items = listOf(item("1")),
                resume = ResumeEntry(item("8").article, scroll = 0.2f),
                showAllRead = true,
                includeCarousel = false
            ).map { it.key }
        )
    }

    @Test
    fun `the more-stories title hides when nothing follows`() {
        val rows = homeFeedRows(
            items = listOf(item("1"), item("2"), item("3"), item("4")),
            resume = null,
            showAllRead = false,
            includeCarousel = true
        )

        assertEquals(false, rows.filterIsInstance<FeedRow.MoreStories>().single().visible)
    }

    @Test
    fun `an empty feed shows an empty state between pills and the footer`() {
        val rows = homeFeedRows(
            items = emptyList(),
            resume = null,
            showAllRead = false,
            includeCarousel = true
        )

        assertEquals(
            listOf("pills", "empty-feed", "more-stories", "footer"),
            rows.map { it.key }
        )
    }

    @Test
    fun `the all-read state replaces the empty feed state`() {
        val rows = homeFeedRows(
            items = emptyList(),
            resume = null,
            showAllRead = true,
            includeCarousel = true
        )

        assertEquals(
            listOf("pills", "all-read", "more-stories", "footer"),
            rows.map { it.key }
        )
    }

    @Test
    fun `source rows open with the empty state and have no pills`() {
        val rows = sourceFeedRows(items = emptyList(), showEmpty = true)

        assertEquals(listOf("empty-feed", "footer"), rows.map { it.key })
    }

    @Test
    fun `source rows split featured and compact bands`() {
        val rows = sourceFeedRows(
            items = (1..9).map { item(it.toString()) },
            showEmpty = false
        )

        assertEquals(
            listOf("featured-carousel", "5", "6", "7", "8", "9", "footer"),
            rows.map { it.key }
        )
        assertEquals(
            listOf(true, true, true, true, false),
            rows.filterIsInstance<FeedRow.Story>().map { it.featured }
        )
        assertEquals(
            listOf(4, 5, 6, 7, 8),
            rows.filterIsInstance<FeedRow.Story>().map { it.snapshotIndex }
        )
    }

    private fun item(id: String) = FeedItem(
        article = ArticleEntity(
            id = id,
            sourceId = "source",
            sourceName = "Source",
            title = "Story $id",
            url = "https://example.test/$id",
            language = "en",
            ingestedAt = 1_700_000_000_000 - 3_600_000,
            excerpt = "A short summary for story $id.",
            imageUrl = null,
            imageWidth = null,
            imageHeight = null,
            fetchedAt = 1_700_000_000_000 - 3_600_000
        ),
        isRead = false
    )
}
