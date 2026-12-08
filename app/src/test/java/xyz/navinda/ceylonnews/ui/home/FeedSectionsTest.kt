package xyz.navinda.ceylonnews.ui.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.data.model.ArticleEntity
import xyz.navinda.ceylonnews.data.model.FeedItem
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
import xyz.navinda.ceylonnews.ui.common.feed.snapshotRows
import xyz.navinda.ceylonnews.ui.common.feed.sourceFeedRows
import xyz.navinda.ceylonnews.ui.common.feed.splitFeedItems

/** Keeps the carousel, separate featured cards and paged rows on distinct items. */
class FeedSectionsTest {
    @Test
    fun `comfortable feed uses four items in each top band`() {
        val sections = splitFeedItems(items(10), includeCarousel = true)

        assertEquals(listOf("1", "2", "3", "4"), sections.carousel.ids())
        assertEquals(listOf("5", "6", "7", "8"), sections.featured.ids())
        assertEquals(8, sections.moreStart)
        assertEquals(2, sections.moreCount)
    }

    @Test
    fun `paging placeholders keep their slots in the row list`() {
        val loaded = items(6)
        val mixed = loaded + listOf<FeedItem?>(null, null)
        val rows = homeFeedRows(
            items = mixed,
            resume = null,
            showAllRead = false,
            includeCarousel = true
        )

        assertTrue(rows.any { it is FeedRow.Placeholder })
        assertEquals(1, snapshotRows(rows)[0])
        assertTrue(snapshotRows(rows).containsKey(6))
    }

    @Test
    fun `compact feed keeps the first four as separate rows`() {
        val sections = splitFeedItems(items(7), includeCarousel = false)

        assertEquals(emptyList<String>(), sections.carousel.ids())
        assertEquals(listOf("1", "2", "3", "4"), sections.featured.ids())
        assertEquals(4, sections.moreStart)
        assertEquals(3, sections.moreCount)
    }

    private fun items(count: Int) = (1..count).map { id ->
        FeedItem(
            article = ArticleEntity(
                id = id.toString(),
                sourceId = "source",
                sourceName = "Source",
                title = "Story $id",
                url = "https://example.test/$id",
                language = "en",
                ingestedAt = id.toLong(),
                excerpt = null,
                imageUrl = null,
                imageWidth = null,
                imageHeight = null,
                fetchedAt = id.toLong()
            ),
            isRead = false
        )
    }

    private fun List<FeedItem?>.ids() = map { it?.article?.id }
}
