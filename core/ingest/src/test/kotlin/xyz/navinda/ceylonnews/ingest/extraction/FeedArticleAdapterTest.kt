package xyz.navinda.ceylonnews.ingest.extraction

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.discovery.FeedEntry

class FeedArticleAdapterTest {
    @Test
    fun `adapter builds feed fallback with its text image and dates`() {
        val page = FeedArticleAdapter.adapt(
            FeedEntry(
                title = "Storm warning",
                url = "https://news.example/story",
                excerpt = "A complete sentence from the feed.",
                contentHtml = null,
                publishedRaw = "2026-12-04T08:00:00Z",
                updatedRaw = null,
                imageUrl = "https://cdn.example/lead.jpg"
            )
        )

        assertNotNull(page)
        assertEquals("feed", page?.extractor)
        assertEquals("https://cdn.example/lead.jpg", page?.image?.url)
        assertTrue(page?.bodyHtml?.contains("A complete sentence") ?: false)
        assertNull(page?.publishedRaw)
    }

    @Test
    fun `adapter rejects feed items without a title or readable body`() {
        assertNull(FeedArticleAdapter.adapt(entry(title = "", excerpt = "Body sentence.")))
        assertNull(FeedArticleAdapter.adapt(entry(title = "Story", excerpt = " ")))
    }

    private fun entry(title: String, excerpt: String) = FeedEntry(
        title = title,
        url = "https://news.example/story",
        excerpt = excerpt,
        contentHtml = null,
        publishedRaw = null,
        updatedRaw = null,
        imageUrl = null
    )
}
