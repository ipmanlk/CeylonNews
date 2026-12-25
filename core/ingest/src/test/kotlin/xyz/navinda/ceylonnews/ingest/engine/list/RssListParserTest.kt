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
    fun `a recipe does not read a nested entry's fields`() {
        val rules = Parse(
            kind = ParseAs.RSS,
            url = Value.One(Extractor(xml = "custom:url"))
        )
        val items = parse(NESTED_FEED, rules).items

        assertEquals(
            listOf("https://example.test/outer", "https://example.test/nested"),
            items.map { it.url }
        )
    }

    @Test
    fun `markup keeps escaped text, cdata and xhtml elements`() {
        val items = parse(MARKUP).items

        assertEquals("<p>Escaped</p>", items[0].excerpt)
        assertEquals("<p>CData</p>", items[1].excerpt)
        assertTrue(items[2].body.orEmpty().contains("<p>Para</p>"))
        assertTrue(
            items[2].body.orEmpty()
                .contains("<a href=\"https://example.test/link\">link</a>")
        )
    }

    @Test
    fun `inline images skip a data placeholder and use the next attribute`() {
        val items = parse(INLINE_DATA).items

        assertEquals("https://cdn.example.test/lazy.jpg", items[0].image)
    }

    @Test
    fun `inline images skip a data placeholder and use the next image`() {
        val items = parse(INLINE_DATA).items

        assertEquals("https://cdn.example.test/after.jpg", items[1].image)
    }

    @Test
    fun `media images skip a data placeholder`() {
        val items = parse(MEDIA_DATA).items

        assertEquals("https://cdn.example.test/media.jpg", items[0].image)
    }

    @Test
    fun `enclosures skip a data placeholder`() {
        val items = parse(ENCLOSURE_DATA).items

        assertEquals("https://cdn.example.test/enclosure.jpg", items[0].image)
    }

    @Test
    fun `a guid is an address only when it is a web permalink`() {
        val items = parse(GUIDS).items

        assertEquals(listOf("https://example.test/guid-story"), items.map { it.url })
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

        val NESTED_FEED = """
            <rss xmlns:custom="https://example.test/custom"><channel>
              <item><title>Outer</title><link>https://example.test/outer</link>
                <item><title>Nested</title><link>https://example.test/inner</link><custom:url>https://example.test/nested</custom:url></item>
              </item>
            </channel></rss>
        """.trimIndent()

        val MARKUP = """
            <rss xmlns:content="http://purl.org/rss/1.0/modules/content/"><channel>
              <item><title>Escaped</title><link>https://example.test/escaped</link><description>&lt;p&gt;Escaped&lt;/p&gt;</description></item>
              <item><title>CData</title><link>https://example.test/cdata</link><description><![CDATA[<p>CData</p>]]></description></item>
              <item><title>Xhtml</title><link>https://example.test/xhtml</link>
                <content:encoded type="xhtml"><div xmlns="http://www.w3.org/1999/xhtml"><p>Para</p><a href="https://example.test/link">link</a></div></content:encoded>
              </item>
            </channel></rss>
        """.trimIndent()

        val INLINE_DATA = """
            <rss><channel>
              <item><title>Attribute</title><link>https://example.test/attribute</link>
                <description><![CDATA[<p><img src="data:image/gif;base64,R0lGOD" data-src="https://cdn.example.test/lazy.jpg"> text</p>]]></description>
              </item>
              <item><title>Next image</title><link>https://example.test/next</link>
                <description><![CDATA[<p><img src="data:image/gif;base64,R0lGOD"><img src="https://cdn.example.test/after.jpg"></p>]]></description>
              </item>
            </channel></rss>
        """.trimIndent()

        val MEDIA_DATA = """
            <rss xmlns:media="http://search.yahoo.com/mrss/"><channel>
              <item><title>Media</title><link>https://example.test/media</link>
                <media:content url="data:image/png;base64,AAA" medium="image"/>
                <media:content url="https://cdn.example.test/media.jpg" medium="image"/>
              </item>
            </channel></rss>
        """.trimIndent()

        val ENCLOSURE_DATA = """
            <rss><channel>
              <item><title>Enclosure</title><link>https://example.test/enclosure</link>
                <enclosure url="data:image/png;base64,AAA" type="image/png"/>
                <enclosure url="https://cdn.example.test/enclosure.jpg" type="image/jpeg"/>
              </item>
            </channel></rss>
        """.trimIndent()

        val GUIDS = """
            <rss><channel>
              <item><title>Permalink</title><guid>https://example.test/guid-story</guid></item>
              <item><title>Not a link</title><guid isPermaLink="false">https://example.test/not-a-link</guid></item>
              <item><title>Tag guid</title><guid>tag:example.test,2026:story</guid></item>
              <item><title>Code guid</title><guid>story-1234</guid></item>
            </channel></rss>
        """.trimIndent()
    }
}
