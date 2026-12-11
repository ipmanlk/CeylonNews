package xyz.navinda.ceylonnews.ingest.discovery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.config.DiscoveryConfig
import xyz.navinda.ceylonnews.ingest.config.DiscoveryType
import xyz.navinda.ceylonnews.ingest.config.ItemConfig
import xyz.navinda.ceylonnews.ingest.config.UrlRule
import xyz.navinda.ceylonnews.ingest.config.UrlRuleType

class HtmlDiscoveryTest {
    @Test
    fun `selectors collect unique filtered canonical links and card metadata`() {
        val html = """
            <article><h2><a href="/news/a?utm_source=home#top">Rain alert</a></h2>
              <p class="summary">Heavy rain expected.</p>
              <img data-src="/img/a.jpg" alt="rain">
            </article>
            <article><h2><a href="/sport/b">Match result</a></h2></article>
            <article><h2><a href="/news/a?utm_source=other">Duplicate</a></h2></article>
        """.trimIndent()
        val config = DiscoveryConfig(
            type = DiscoveryType.Html,
            url = "https://news.example/latest",
            linkSelectors = listOf("article h2 a"),
            urlRules = listOf(
                UrlRule(UrlRuleType.FilterPrefix, value = "/news/"),
                UrlRule(UrlRuleType.Prepend, value = "https://news.example")
            ),
            item = ItemConfig(excerptSelector = ".summary", imageSelector = "img")
        )

        val result = HtmlDiscovery.parse(html, config.url, config)

        assertEquals(1, result.size)
        assertEquals("https://news.example/news/a", result.single().url)
        assertEquals("Rain alert", result.single().title)
        assertEquals("Heavy rain expected.", result.single().excerpt)
        assertEquals("https://news.example/img/a.jpg", result.single().imageUrl)
    }

    @Test
    fun `an image-only card link borrows the title from its duplicate`() {
        val html = """
            <div class="card"><a href="/news/a"><img src="/img/a.jpg" alt=""></a></div>
            <div class="card"><a href="/news/a">Full headline</a></div>
        """.trimIndent()
        val config = DiscoveryConfig(
            type = DiscoveryType.Html,
            url = "https://news.example/latest",
            linkSelectors = listOf(".card a"),
            item = ItemConfig(imageSelector = "img")
        )

        val result = HtmlDiscovery.parse(html, config.url, config)

        assertEquals(1, result.size)
        assertEquals("Full headline", result.single().title)
        assertEquals("https://news.example/img/a.jpg", result.single().imageUrl)
    }

    @Test
    fun `lazy image source set prefers its widest candidate`() {
        val result = HtmlDiscovery.parse(
            "<a href='/story'><img src='/small.jpg' srcset='/small.jpg 320w, /large.jpg 900w'></a>",
            "https://news.example/list",
            DiscoveryConfig(
                type = DiscoveryType.Html,
                url = "https://news.example/list",
                linkSelectors = listOf("a"),
                item = ItemConfig(imageSelector = "img")
            )
        )

        assertTrue(result.single().imageUrl.orEmpty().endsWith("/large.jpg"))
    }

    @Test
    fun `card timestamps come from a time element or a configured selector`() {
        val html = """
            <article>
              <h2><a href="/news/one">First</a></h2>
              <time datetime="2026-12-07T17:06:14+05:30">December 7, 2026</time>
            </article>
            <article>
              <h2><a href="/news/two">Second</a></h2>
              <span class="card-date">5 hours ago</span>
            </article>
        """.trimIndent()
        val config = DiscoveryConfig(
            type = DiscoveryType.Html,
            url = "https://news.example/list",
            linkSelectors = listOf("article h2 a"),
            item = ItemConfig(
                titleSelector = "h2",
                timestampSelector = ".card-date"
            )
        )

        val result = HtmlDiscovery.parse(html, config.url, config)

        assertEquals(2, result.size)
        assertEquals("2026-12-07T17:06:14+05:30", result[0].publishedRaw)
        assertEquals("5 hours ago", result[1].publishedRaw)
    }

    @Test
    fun `a dated sidebar card supplies the main card timestamp`() {
        val html = """
            <article><h2><a href="/news/one">One story</a></h2></article>
            <div class="sidebar">
              <a href="/news/one">One story</a>
              <span itemprop="datePublished">Dec 07, 2026</span>
            </div>
        """.trimIndent()
        val config = DiscoveryConfig(
            type = DiscoveryType.Html,
            url = "https://news.example/list",
            linkSelectors = listOf("article h2 a")
        )

        val result = HtmlDiscovery.parse(html, config.url, config)

        assertEquals(1, result.size)
        assertEquals("Dec 07, 2026", result.single().publishedRaw)
    }

    @Test
    fun `lazy data source wins over a data URI placeholder`() {
        val result = HtmlDiscovery.parse(
            "<a href='/story'><img src='data:image/svg+xml;base64,AA' " +
                "data-src='/img/story.jpg'></a>",
            "https://news.example/list",
            DiscoveryConfig(
                type = DiscoveryType.Html,
                url = "https://news.example/list",
                linkSelectors = listOf("a")
            )
        )

        assertEquals("https://news.example/img/story.jpg", result.single().imageUrl)
    }

    @Test
    fun `plain http card images are upgraded for a secure listing`() {
        val result = HtmlDiscovery.parse(
            "<a href='/story'><img src='http://news.example/img/story.jpg'></a>",
            "https://news.example/list",
            DiscoveryConfig(
                type = DiscoveryType.Html,
                url = "https://news.example/list",
                linkSelectors = listOf("a")
            )
        )

        assertEquals("https://news.example/img/story.jpg", result.single().imageUrl)
    }

    @Test
    fun `empty card title falls back to a readable article URL slug`() {
        val result = HtmlDiscovery.parse(
            "<a href='/breaking_news/Heavy-rain-alert/11-12345'><img src='/rain.jpg'></a>",
            "https://news.example/latest",
            DiscoveryConfig(
                type = DiscoveryType.Html,
                url = "https://news.example/latest",
                linkSelectors = listOf("a")
            )
        )

        assertEquals("Heavy rain alert", result.single().title)
    }
}
