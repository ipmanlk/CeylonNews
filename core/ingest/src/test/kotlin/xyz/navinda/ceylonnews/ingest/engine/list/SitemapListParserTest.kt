package xyz.navinda.ceylonnews.ingest.engine.list

import kotlin.system.measureTimeMillis
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.engine.TimeSource
import xyz.navinda.ceylonnews.ingest.recipe.Extractor
import xyz.navinda.ceylonnews.ingest.recipe.Parse
import xyz.navinda.ceylonnews.ingest.recipe.ParseAs
import xyz.navinda.ceylonnews.ingest.recipe.Value

class SitemapListParserTest {
    private val dates = ListTestDates.dates

    private fun parse(answer: String): ParsedList =
        ListParser.parse(
            Parse(kind = ParseAs.SITEMAP),
            answer,
            "https://example.test/sitemap.xml",
            dates
        )

    @Test
    fun `a sitemap reads addresses, news titles, images and dates`() {
        val list = parse(SITEMAP)

        assertEquals(false, list.sitemapIndex)
        assertEquals(2, list.items.size)
        val published = list.items[0]
        assertEquals("https://example.test/story/one", published.url)
        assertEquals("Story one", published.title)
        assertEquals("https://cdn.example.test/one.jpg", published.image)
        assertNotNull(published.time)
        assertEquals("2026-12-04T04:30:00Z", published.time?.at?.toString())
        assertEquals(TimeSource.LIST, published.time?.source)

        val modified = list.items[1]
        assertEquals("https://example.test/story/two", modified.url)
        assertNull(modified.title)
        assertEquals("2026-12-03T18:00:00Z", modified.time?.at?.toString())
        assertEquals(TimeSource.UPDATED, modified.time?.source)
    }

    @Test
    fun `an index names child sitemaps`() {
        val list = parse(INDEX)

        assertTrue(list.sitemapIndex)
        assertEquals(
            listOf(
                "https://example.test/sitemap-1.xml",
                "https://example.test/sitemap-2.xml"
            ),
            list.items.map { it.url }
        )
    }

    @Test
    fun `damaged sitemap keeps readable entries and skips those without loc`() {
        val list = parse(DAMAGED)

        assertEquals(
            listOf("https://example.test/one", "https://example.test/three"),
            list.items.map { it.url }
        )
    }

    @Test
    fun `a recipe does not read a nested entry's loc`() {
        val rules = Parse(
            kind = ParseAs.SITEMAP,
            url = Value.One(Extractor(xml = "loc"))
        )
        val list = ListParser.parse(rules, NESTED, "https://example.test/sitemap.xml", dates)

        assertEquals(1, list.items.size)
        assertEquals("https://example.test/inner", list.items[0].url)
    }

    @Test
    fun `empty and unusable answers give no entries`() {
        assertTrue(parse("").items.isEmpty())
        assertTrue(parse("<urlset></urlset>").items.isEmpty())
        assertTrue(parse("not xml").items.isEmpty())
    }

    @Test
    fun `ten thousand entries are read in under two seconds`() {
        val warm = manyEntries(2_000)
        parse(warm)
        parse(warm)
        val sitemap = manyEntries(10_000)

        var list = ParsedList()
        val elapsed = measureTimeMillis { list = parse(sitemap) }

        assertEquals(10_000, list.items.size)
        assertTrue("10,000 entries took $elapsed ms", elapsed < 2_000)
    }

    private fun manyEntries(count: Int): String = buildString {
        append("<urlset>")
        repeat(count) { index ->
            append("<url><loc>https://example.test/story/")
            append(index)
            append("</loc><lastmod>2026-12-04T10:00:00Z</lastmod></url>")
        }
        append("</urlset>")
    }

    private companion object {
        val SITEMAP = """
            <?xml version="1.0" encoding="UTF-8"?>
            <urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9"
                    xmlns:news="http://www.google.com/schemas/sitemap-news/0.9"
                    xmlns:image="http://www.google.com/schemas/sitemap-image/1.1">
              <url>
                <loc>https://example.test/story/one</loc>
                <news:publication_date>2026-12-04T10:00:00+05:30</news:publication_date>
                <news:title>Story one</news:title>
                <image:image>
                  <image:loc>https://cdn.example.test/one.jpg</image:loc>
                </image:image>
              </url>
              <url>
                <loc>https://example.test/story/two</loc>
                <lastmod>2026-12-03T18:00:00Z</lastmod>
              </url>
            </urlset>
        """.trimIndent()

        val INDEX = """
            <sitemapindex xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">
              <sitemap><loc>https://example.test/sitemap-1.xml</loc></sitemap>
              <sitemap><loc>https://example.test/sitemap-2.xml</loc></sitemap>
            </sitemapindex>
        """.trimIndent()

        val DAMAGED = """
            <urlset>
              <url><loc>https://example.test/one</loc><lastmod>2026-12-04T10:00:00Z</lastmod>
              <url><loc></loc><lastmod>2026-12-04T10:00:00Z</lastmod></url>
              <url><loc>https://example.test/three</loc></url>
        """.trimIndent()

        val NESTED = """
            <urlset>
              <url><lastmod>2026-12-04T10:00:00Z</lastmod>
                <url><loc>https://example.test/inner</loc></url>
              </url>
            </urlset>
        """.trimIndent()
    }
}
