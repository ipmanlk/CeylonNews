package xyz.navinda.ceylonnews.ingest.discovery

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class FeedParserTest {
    @Test
    fun `RSS entries are decoded with dates and image fallback`() = runTest {
        val feed = """
            <rss version="2.0"><channel>
              <item>
                <title>News &amp; updates</title>
                <link>/article/one?utm_source=rss</link>
                <description><![CDATA[<p>Summary text</p>]]></description>
                <pubDate>Tue, 03 Dec 2024 10:00:00 +0530</pubDate>
                <enclosure url="/images/one.jpg" type="image/jpeg" />
              </item>
              <item><title>Duplicate</title><link>https://news.example/article/one</link></item>
            </channel></rss>
        """.trimIndent()

        val entries = FeedParser.parse(feed, "https://news.example/feed.xml")

        assertEquals(1, entries.size)
        assertEquals("News & updates", entries.single().title)
        assertEquals("https://news.example/article/one", entries.single().url)
        assertEquals("Summary text", entries.single().excerpt)
        assertEquals("Tue, 03 Dec 2024 10:00:00 +0530", entries.single().publishedRaw)
        assertEquals("https://news.example/images/one.jpg", entries.single().imageUrl)
    }

    @Test
    fun `Atom links and updated timestamp are resolved`() = runTest {
        val feed = """
            <feed xmlns="http://www.w3.org/2005/Atom">
              <entry><title>Atom news</title><link rel="alternate" href="/story" />
                <summary>Summary</summary><updated>2024-12-03T10:00:00Z</updated>
              </entry>
            </feed>
        """.trimIndent()

        val entries = FeedParser.parse(feed, "https://news.example/feed.xml")

        assertEquals("https://news.example/story", entries.single().url)
        assertEquals("2024-12-03T10:00:00Z", entries.single().updatedRaw)
    }

    @Test
    fun `RSS images embedded in item markup are used without media metadata`() = runTest {
        val feed = """
            <rss version="2.0"><channel><item>
              <title>Inline image</title>
              <link>/story</link>
              <description><![CDATA[<p>Summary</p><img data-src="/images/story.jpg">]]></description>
            </item></channel></rss>
        """.trimIndent()

        val entries = FeedParser.parse(feed, "https://news.example/feed.xml")

        assertEquals("https://news.example/images/story.jpg", entries.single().imageUrl)
    }

    @Test
    fun `recoverable RSS entries are used when the feed parser returns none`() = runTest {
        val feed = """
            <rss version="2.0"><channel></channel></rss>
            <item>
              <title>Recovered item</title>
              <link>https://news.example/recovered</link>
              <description>Recoverable summary</description>
            </item>
        """.trimIndent()

        val entries = FeedParser.parse(feed, "https://news.example/feed.xml")

        assertEquals(1, entries.size)
        assertEquals("Recovered item", entries.single().title)
        assertEquals("https://news.example/recovered", entries.single().url)
        assertEquals("Recoverable summary", entries.single().excerpt)
    }
}
