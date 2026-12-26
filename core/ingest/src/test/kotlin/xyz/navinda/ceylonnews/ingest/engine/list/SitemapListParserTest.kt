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
    fun `reading time grows with the entry count rather than its square`() {
        val small = manyEntries(SMALL_ENTRIES)
        val large = manyEntries(LARGE_ENTRIES)
        parse(small)
        parse(large)
        parse(large)

        val smallMs = bestOf(TRIES) { assertEquals(SMALL_ENTRIES, parse(small).items.size) }
        val largeMs = bestOf(TRIES) { assertEquals(LARGE_ENTRIES, parse(large).items.size) }

        println(
            "sitemap parse: $SMALL_ENTRIES entries in $smallMs ms, " +
                "$LARGE_ENTRIES entries in $largeMs ms"
        )
        assertPerItemDoesNotGrow("sitemap parse", SMALL_ENTRIES, smallMs, LARGE_ENTRIES, largeMs)
        assertTrue("$LARGE_ENTRIES entries took $largeMs ms", largeMs < 20_000)
    }

    private fun bestOf(tries: Int, block: () -> Unit): Long =
        (1..tries).minOf { measureTimeMillis(block) }

    /**
     * Compares the time per entry at two sizes. Linear reading keeps the cost
     * nearly flat; quadratic reading multiplies it by [SIZE_RATIO], so a factor
     * of [GROWTH_LIMIT] still fails only a square or worse. The fastest of
     * several tries ignores stalls caused by other work on the machine.
     */
    private fun assertPerItemDoesNotGrow(
        label: String,
        smallSize: Int,
        smallMs: Long,
        largeSize: Int,
        largeMs: Long
    ) {
        val smallPerItem = smallMs.coerceAtLeast(1).toDouble() / smallSize
        val largePerItem = largeMs.toDouble() / largeSize
        assertTrue(
            "$label: $smallSize entries in $smallMs ms, $largeSize in $largeMs ms",
            largePerItem <= smallPerItem * GROWTH_LIMIT
        )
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
        const val SMALL_ENTRIES = 2_000
        const val LARGE_ENTRIES = 8_000
        const val TRIES = 3
        const val SIZE_RATIO = LARGE_ENTRIES / SMALL_ENTRIES
        const val GROWTH_LIMIT = SIZE_RATIO - 1.0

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
