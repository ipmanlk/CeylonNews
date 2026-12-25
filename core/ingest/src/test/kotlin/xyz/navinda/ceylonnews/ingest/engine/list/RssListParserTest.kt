package xyz.navinda.ceylonnews.ingest.engine.list

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.engine.ParsedTime
import xyz.navinda.ceylonnews.ingest.engine.TimePrecision
import xyz.navinda.ceylonnews.ingest.engine.TimeSource
import xyz.navinda.ceylonnews.ingest.recipe.Extractor
import xyz.navinda.ceylonnews.ingest.recipe.Parse
import xyz.navinda.ceylonnews.ingest.recipe.ParseAs
import xyz.navinda.ceylonnews.ingest.recipe.Value

class RssListParserTest {
    private val dates = ListTestDates.dates

    private fun parse(answer: String, rules: Parse = Parse(kind = ParseAs.RSS)): ParsedList =
        ListParser.parse(rules, answer, "https://example.test/feed.xml", dates)

    @Test
    fun `rss reads built-in fields, a media image and a date`() {
        val items = parse(RSS).items

        assertEquals(2, items.size)
        val first = items[0]
        assertEquals("https://example.test/first", first.url)
        assertEquals("First story", first.title)
        assertEquals("<p>First summary</p>", first.excerpt)
        assertEquals("<p>First body</p>", first.body)
        assertEquals("https://cdn.example.test/first.jpg", first.image)
        assertTime(first.time, "2026-12-04T04:00:00Z", TimeSource.LIST)

        val second = items[1]
        assertEquals("/second", second.url)
        assertEquals("Second & last", second.title)
        assertEquals("https://cdn.example.test/second.jpg", second.image)
        assertTime(second.time, "2026-12-04T06:15:00Z", TimeSource.LIST)
    }

    @Test
    fun `atom prefers an alternate link and the published time`() {
        val items = parse(ATOM).items

        assertEquals(1, items.size)
        val story = items[0]
        assertEquals("/atom/story", story.url)
        assertEquals("Atom story", story.title)
        assertEquals("Atom summary", story.excerpt)
        assertNull(story.image)
        assertTime(story.time, "2026-12-04T04:30:00Z", TimeSource.LIST)
    }

    @Test
    fun `an atom entry with only an updated time uses the modified source`() {
        val items = parse(UPDATED_ATOM).items

        assertEquals(1, items.size)
        assertTime(items[0].time, "2026-12-04T08:00:00Z", TimeSource.UPDATED)
    }

    @Test
    fun `damaged xml keeps the cards that can be read`() {
        val items = parse(DAMAGED).items

        assertEquals(
            listOf(
                "https://example.test/one",
                "https://example.test/two",
                "https://example.test/three"
            ),
            items.map {
                it.url
            }
        )
        assertEquals("Kept & one", items[0].title)
        assertEquals("Kept two", items[1].title)
        assertNotNull(items[1].time)
        assertFalse(items[0].excerpt.orEmpty().contains("Kept two"))
        assertFalse(items[0].body.orEmpty().contains("Kept three"))
    }

    @Test
    fun `a card without a link is ignored and the rest stay`() {
        val items = parse(DAMAGED).items

        assertTrue(items.none { it.title == "No link" })
        assertEquals(3, items.size)
    }

    @Test
    fun `a recipe value replaces the built-in title`() {
        val rules = Parse(
            kind = ParseAs.RSS,
            title = Value.One(Extractor(xml = "custom:title"))
        )
        val items = parse(OVERRIDE, rules).items

        assertEquals("Custom title", items[0].title)
    }

    @Test
    fun `empty and unusable answers give no cards`() {
        assertTrue(parse("").items.isEmpty())
        assertTrue(parse("   ".trimIndent() + "\n").items.isEmpty())
        assertTrue(parse("<rss><channel></channel></rss>").items.isEmpty())
        assertTrue(parse("not xml at all").items.isEmpty())
    }

    private fun assertTime(time: ParsedTime?, at: String, source: TimeSource) {
        assertNotNull(time)
        assertEquals(at, time?.at?.toString())
        assertEquals(TimePrecision.EXACT, time?.precision)
        assertEquals(source, time?.source)
    }

    private companion object {
        val RSS = """
            <?xml version="1.0" encoding="UTF-8"?>
            <rss version="2.0"
                 xmlns:media="http://search.yahoo.com/mrss/"
                 xmlns:dc="http://purl.org/dc/elements/1.1/"
                 xmlns:content="http://purl.org/rss/1.0/modules/content/">
              <channel>
                <title>Sample news</title>
                <item>
                  <title>First story</title>
                  <link>https://example.test/first</link>
                  <dc:date>2026-12-04T09:30:00+05:30</dc:date>
                  <description><![CDATA[<p>First summary</p>]]></description>
                  <media:content url="https://cdn.example.test/first.jpg" medium="image"/>
                  <content:encoded><![CDATA[<p>First body</p>]]></content:encoded>
                </item>
                <item>
                  <title>Second &amp; last</title>
                  <link>/second</link>
                  <pubDate>Fri, 04 Dec 2026 06:15:00 +0000</pubDate>
                  <description><![CDATA[<p>Lead <img src="https://cdn.example.test/second.jpg"> text</p>]]></description>
                  <guid isPermaLink="false">tag:example.test,2026:second</guid>
                </item>
              </channel>
            </rss>
        """.trimIndent()

        val ATOM = """
            <feed xmlns="http://www.w3.org/2005/Atom">
              <title>Atom feed</title>
              <entry>
                <title>Atom story</title>
                <link rel="alternate" href="/atom/story"/>
                <link rel="enclosure" href="https://cdn.example.test/a.mp3" type="audio/mpeg"/>
                <published>2026-12-04T10:00:00+05:30</published>
                <updated>2026-12-04T11:00:00+05:30</updated>
                <summary>Atom summary</summary>
              </entry>
            </feed>
        """.trimIndent()

        val UPDATED_ATOM = """
            <feed xmlns="http://www.w3.org/2005/Atom">
              <entry>
                <title>Only modified</title>
                <link href="https://example.test/modified"/>
                <updated>2026-12-04T13:30:00+05:30</updated>
              </entry>
            </feed>
        """.trimIndent()

        val DAMAGED = """
            <rss version="2.0"><channel>
            <item><title>Kept & one</title><link>https://example.test/one</link><description>Text<p>open
            <item><title>Kept two</title><link>https://example.test/two</link><pubDate>Wed, 03 Dec 2026 10:00:00 +0000</pubDate></item>
            <item><title>No link</title></item>
            <item><title>Kept three</title><link>https://example.test/three</link></item>
            </channel>
        """.trimIndent()

        val OVERRIDE = """
            <rss version="2.0" xmlns:custom="https://example.test/custom"><channel>
              <item>
                <custom:title>Custom title</custom:title>
                <title>Built-in title</title>
                <link>https://example.test/override</link>
              </item>
            </channel></rss>
        """.trimIndent()
    }
}
