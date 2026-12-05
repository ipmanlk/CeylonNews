package xyz.navinda.ceylonnews.ui.home

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.data.db.FeedItem
import xyz.navinda.ceylonnews.data.db.entity.ArticleEntity

/**
 * A feed with visible rows never adds the hidden-read explanation, even when
 * the rows themselves are read and the hide-read filter is on.
 */
class HomeHideReadTest {
    @Test
    fun `a visible feed never shows the hidden-read explanation`() {
        val rows = homeFeedRows(
            items = listOf(item("1", read = true)),
            resume = null,
            showAllRead = false,
            includeCarousel = false
        )

        assertTrue(
            "the visible story should keep its row",
            rows.any { it is FeedRow.Story }
        )
        assertFalse(
            "no hidden-read explanation while a story is visible",
            rows.contains(FeedRow.AllRead)
        )
    }

    private fun item(id: String, read: Boolean) = FeedItem(article = article(id), isRead = read)

    private fun article(id: String) = ArticleEntity(
        id = id,
        sourceId = "source",
        sourceName = "Source",
        title = "Story $id",
        url = "https://example.test/$id",
        language = "en",
        ingestedAt = NOW - 3_600_000,
        excerpt = null,
        imageUrl = null,
        imageWidth = null,
        imageHeight = null,
        fetchedAt = NOW - 3_600_000
    )

    private companion object {
        const val NOW = 1_700_000_000_000
    }
}
