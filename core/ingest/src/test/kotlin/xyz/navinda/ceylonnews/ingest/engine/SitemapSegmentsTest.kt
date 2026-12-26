package xyz.navinda.ceylonnews.ingest.engine

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.engine.list.SitemapEntry
import xyz.navinda.ceylonnews.ingest.engine.list.SitemapSegments

class SitemapSegmentsTest {
    private val base = "https://example.test"

    @Test
    fun `a date in every name orders newest first`() {
        val ordered = SitemapSegments.order(
            listOf(
                SitemapEntry("$base/sitemap-2026-12-01.xml"),
                SitemapEntry("$base/sitemap-2026-12-04.xml"),
                SitemapEntry("$base/sitemap-2026-12-02.xml")
            )
        )
        assertEquals(
            listOf(
                "$base/sitemap-2026-12-04.xml",
                "$base/sitemap-2026-12-02.xml",
                "$base/sitemap-2026-12-01.xml"
            ),
            ordered?.addresses
        )
        assertFalse(ordered?.numbered ?: true)
    }

    @Test
    fun `the index lastmod orders when every child has one`() {
        val ordered = SitemapSegments.order(
            listOf(
                SitemapEntry("$base/alpha.xml", Instant.parse("2026-12-01T00:00:00Z")),
                SitemapEntry("$base/beta.xml", Instant.parse("2026-12-04T00:00:00Z")),
                SitemapEntry("$base/gamma.xml", Instant.parse("2026-12-02T00:00:00Z"))
            )
        )
        assertEquals(
            listOf("$base/beta.xml", "$base/gamma.xml", "$base/alpha.xml"),
            ordered?.addresses
        )
        assertFalse(ordered?.numbered ?: true)
    }

    @Test
    fun `numbers order highest first and probing starts above the highest`() {
        val ordered = SitemapSegments.order(
            listOf(
                SitemapEntry("$base/sitemap-1.xml"),
                SitemapEntry("$base/sitemap-5.xml"),
                SitemapEntry("$base/sitemap-3.xml")
            )
        )
        assertEquals(
            listOf("$base/sitemap-5.xml", "$base/sitemap-3.xml", "$base/sitemap-1.xml"),
            ordered?.addresses
        )
        assertTrue(ordered?.numbered ?: false)
        assertEquals(6, SitemapSegments.probeStart(ordered?.addresses.orEmpty()))
        assertEquals("$base/sitemap-6.xml", SitemapSegments.withNumber("$base/sitemap-5.xml", 6))
    }

    @Test
    fun `children that no rule can order are not guessed at`() {
        val ordered = SitemapSegments.order(
            listOf(SitemapEntry("$base/alpha.xml"), SitemapEntry("$base/beta.xml"))
        )
        assertNull(ordered)
    }
}
