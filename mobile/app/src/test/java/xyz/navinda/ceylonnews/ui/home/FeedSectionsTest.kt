package xyz.navinda.ceylonnews.ui.home

import org.junit.Assert.assertEquals
import org.junit.Test
import xyz.navinda.ceylonnews.data.db.FeedItem
import xyz.navinda.ceylonnews.data.db.entity.ArticleEntity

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

    private fun List<FeedItem>.ids() = map { it.article.id }
}
