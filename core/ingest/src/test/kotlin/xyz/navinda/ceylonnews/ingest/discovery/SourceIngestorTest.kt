package xyz.navinda.ceylonnews.ingest.discovery

import java.net.InetAddress
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Dns
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.config.DiscoveryConfig
import xyz.navinda.ceylonnews.ingest.config.DiscoveryType
import xyz.navinda.ceylonnews.ingest.config.ExtractionConfig
import xyz.navinda.ceylonnews.ingest.config.SourceConfig
import xyz.navinda.ceylonnews.ingest.config.SourceLanguage
import xyz.navinda.ceylonnews.ingest.config.ThumbnailListingConfig
import xyz.navinda.ceylonnews.ingest.http.HttpFetcher
import xyz.navinda.ceylonnews.ingest.http.RequestGate
import xyz.navinda.ceylonnews.ingest.http.RobotsDecision
import xyz.navinda.ceylonnews.ingest.http.RobotsEvaluator

class SourceIngestorTest {
    @Test
    fun `Derana listing srcset fills an image-less RSS candidate`() = runTest {
        val server = MockWebServer()
        server.start()
        val host = "adaderana.lk"
        val listingUrl = server.url("/")
            .newBuilder()
            .host(host)
            .build()
        server.enqueue(
            MockResponse.Builder()
                .body(
                    """
                    <a href="/news/253053">
                      <img srcset="/_next/image?url=https%3A%2F%2Fmedia.adaderanaenglish.lk%2Farticles%2F253053%2Flead.jpg&amp;w=256&amp;q=60 256w,
                                  /_next/image?url=https%3A%2F%2Fmedia.adaderanaenglish.lk%2Farticles%2F253053%2Flead.jpg&amp;w=768&amp;q=60 768w">
                    </a>
                    """.trimIndent()
                )
                .build()
        )
        try {
            val client = OkHttpClient.Builder()
                .dns(Dns { listOf(InetAddress.getByName("127.0.0.1")) })
                .build()
            val browser = SourceBrowserRenderer { _ ->
                feed(
                    "<item><title>Latest Derana story</title>" +
                        "<link>https://adaderana.lk/news/253053</link></item>"
                )
            }
            val language = language("https://adaderana.lk/rss.xml").copy(
                discovery = DiscoveryConfig(
                    type = DiscoveryType.Rss,
                    url = "https://adaderana.lk/rss.xml",
                    browser = true,
                    thumbnailListing = ThumbnailListingConfig(
                        url = listingUrl.toString(),
                        linkSelector = "a[href*='/news/']"
                    )
                ),
                siteHost = host
            )

            val batch = ingestor(
                client = client,
                browser = browser
            ).discover(source().copy(id = "derana", name = "Derana"), language, foreground = true)

            assertEquals(1, batch.candidates.size)
            assertEquals(
                "https://media.adaderanaenglish.lk/articles/253053/lead.jpg",
                batch.candidates.single().imageUrl
            )
            assertEquals(1, server.requestCount)
        } finally {
            server.close()
        }
    }

    @Test
    fun `discovery redirects stay within the publisher domain`() = runTest {
        val server = MockWebServer()
        server.enqueue(
            MockResponse.Builder()
                .code(302)
                .addHeader("Location", "https://metadata.example.net/latest")
                .build()
        )
        server.start()
        try {
            val client = OkHttpClient.Builder()
                .dns(Dns { listOf(InetAddress.getByName("127.0.0.1")) })
                .build()
            val url = server.url("/feed")
                .newBuilder()
                .host("news.example.com")
                .build()
            val language = language(url.toString()).copy(siteHost = "news.example.com")
            val result = runCatching {
                ingestor(client = client).discover(source(), language)
            }
            val failure = (result.exceptionOrNull() as? SourceIngestException)?.failure

            assertEquals(IngestFailureKind.Blocked, failure?.kind)
            assertEquals("publisher_host_rejected", failure?.detail)
            assertEquals(1, server.requestCount)
        } finally {
            server.close()
        }
    }

    @Test
    fun `feed discovery stores validators and applies item cap and order`() = runTest {
        val server = MockWebServer()
        server.start()
        server.enqueue(
            MockResponse.Builder()
                .addHeader("ETag", "feed-v1")
                .addHeader("Last-Modified", "Thu, 03 Dec 2026 12:00:00 GMT")
                .body(
                    feed(
                        """
                    <item><title>First</title><link>${server.url("/one")}</link>
                      <pubDate>Thu, 03 Dec 2026 12:00:00 GMT</pubDate></item>
                    <item><title>Second</title><link>${server.url("/two")}</link></item>
                    <item><title>Third</title><link>${server.url("/three")}</link></item>
                        """.trimIndent()
                    )
                )
                .build()
        )
        try {
            val ingestor = ingestor()
            val batch = ingestor.discover(
                source(),
                language(server.url("/feed.xml").toString()).copy(maxItems = 2)
            )

            assertEquals(2, batch.candidates.size)
            assertEquals("First", batch.candidates[0].title)
            assertEquals(0, batch.candidates[0].feedPosition)
            assertEquals("Second", batch.candidates[1].title)
            assertEquals("feed-v1", batch.validators.etag)
            assertEquals("Thu, 03 Dec 2026 12:00:00 GMT", batch.validators.lastModified)
        } finally {
            server.close()
        }
    }

    @Test
    fun `audit item cap can exceed the configured refresh cap`() = runTest {
        val server = MockWebServer()
        server.start()
        server.enqueue(
            MockResponse.Builder()
                .body(
                    feed(
                        """
                    <item><title>First</title><link>${server.url("/one")}</link></item>
                    <item><title>Second</title><link>${server.url("/two")}</link></item>
                        """.trimIndent()
                    )
                )
                .build()
        )
        try {
            val batch = ingestor().discover(
                source(),
                language(server.url("/feed.xml").toString()).copy(maxItems = 1),
                maxItemsOverride = 2
            )

            assertEquals(2, batch.candidates.size)
        } finally {
            server.close()
        }
    }

    @Test
    fun `discovery sends conditional validators and preserves them after not modified`() = runTest {
        val server = MockWebServer()
        server.enqueue(MockResponse.Builder().code(304).build())
        server.start()
        try {
            val validators = SourceValidators("feed-v2", "Thu, 03 Dec 2026 12:00:00 GMT")
            val batch = ingestor().discover(
                source(),
                language(server.url("/feed.xml").toString()),
                validators
            )
            val request = server.takeRequest(1, TimeUnit.SECONDS)

            assertTrue(batch.notModified)
            assertTrue(batch.candidates.isEmpty())
            assertEquals(validators, batch.validators)
            assertEquals("feed-v2", request?.headers?.get("If-None-Match"))
            assertEquals(validators.lastModified, request?.headers?.get("If-Modified-Since"))
        } finally {
            server.close()
        }
    }

    @Test
    fun `browser discovery waits for foreground and does not fetch in background`() = runTest {
        var renderCount = 0
        var renderedRequest: BrowserRenderRequest? = null
        val browser = SourceBrowserRenderer { request ->
            renderedRequest = request
            renderCount++
            feed("<item><title>Story</title><link>https://news.example/story</link></item>")
        }
        val source = source()
        val language = language("https://news.example/feed.xml").copy(
            discovery = DiscoveryConfig(
                type = DiscoveryType.Rss,
                url = "https://news.example/feed.xml",
                browser = true
            ),
            siteHost = "news.example",
            extraction = ExtractionConfig(allowXhr = listOf("firestore.googleapis.com"))
        )
        val ingestor = ingestor(browser = browser)

        val deferred = ingestor.discover(source, language)
        assertEquals(0, renderCount)
        val foreground = ingestor.discover(source, language, foreground = true)

        assertTrue(deferred.browserDeferred)
        assertEquals(1, foreground.candidates.size)
        assertEquals(1, renderCount)
        assertEquals(listOf("firestore.googleapis.com"), renderedRequest?.allowXhr)
        assertEquals("news.example", renderedRequest?.siteHost)
    }

    @Test
    fun `browser discovery preserves typed renderer failures`() = runTest {
        val browser = SourceBrowserRenderer { request ->
            throw IllegalStateException(
                "renderer failed",
                SourceIngestException(
                    IngestFailure(
                        IngestFailureKind.BrowserUnavailable,
                        request.url,
                        detail = "activity_unavailable"
                    )
                )
            )
        }
        val source = source()
        val language = language("https://news.example/feed.xml").copy(
            discovery = DiscoveryConfig(
                type = DiscoveryType.Rss,
                url = "https://news.example/feed.xml",
                browser = true
            )
        )
        val result = runCatching {
            ingestor(browser = browser).discover(source, language, foreground = true)
        }
        val failure = (result.exceptionOrNull() as? SourceIngestException)?.failure

        assertEquals(IngestFailureKind.BrowserUnavailable, failure?.kind)
        assertEquals("activity_unavailable", failure?.detail)
    }

    @Test
    fun `robots denial uses feed content fallback when available`() = runTest {
        val blocked = ingestor(robots = RobotsEvaluator { _, _ -> RobotsDecision(false, 0) })
        val page = blocked.extractArticle(
            source(),
            language("https://news.example/feed.xml"),
            SourceArticleCandidate(
                url = "https://news.example/story",
                title = "Story",
                excerpt = "A complete feed sentence.",
                contentHtml = null,
                feedPublishedRaw = null,
                feedUpdatedRaw = null,
                imageUrl = null,
                feedPosition = 0
            )
        )

        assertEquals("feed", page?.extractor)
        assertFalse(page?.bodyHtml.isNullOrBlank())
    }

    @Test
    fun `missing article page uses its feed summary`() = runTest {
        val browser = SourceBrowserRenderer { request ->
            throw SourceIngestException(
                IngestFailure(IngestFailureKind.Http, request.url, status = 404)
            )
        }
        val language = language("https://news.example/feed.xml").copy(
            siteHost = "news.example",
            extraction = ExtractionConfig(browser = true)
        )
        val page = ingestor(browser = browser).extractArticle(
            source(),
            language,
            SourceArticleCandidate(
                url = "https://news.example/story",
                title = "Story",
                excerpt = "A complete feed sentence.",
                contentHtml = null,
                feedPublishedRaw = null,
                feedUpdatedRaw = null,
                imageUrl = null,
                feedPosition = 0
            ),
            foreground = true
        )

        assertEquals("feed", page?.extractor)
        assertTrue(page?.bodyHtml?.contains("A complete feed sentence.") ?: false)
    }

    @Test
    fun `article links outside the publisher return feed content without fetching`() = runTest {
        var robotsChecks = 0
        val restricted = ingestor(
            robots = RobotsEvaluator { _, _ ->
                robotsChecks++
                RobotsDecision(true, 0)
            }
        )
        val page = restricted.extractArticle(
            source(),
            language("https://news.example/feed.xml"),
            SourceArticleCandidate(
                url = "https://metadata.example/latest",
                title = "Story",
                excerpt = "A complete feed sentence.",
                contentHtml = null,
                feedPublishedRaw = null,
                feedUpdatedRaw = null,
                imageUrl = null,
                feedPosition = 0
            )
        )

        assertEquals("feed", page?.extractor)
        assertEquals(0, robotsChecks)
    }

    @Test
    fun `cards without listing dates read the article metadata once`() = runTest {
        val server = MockWebServer()
        server.start()
        server.enqueue(
            MockResponse.Builder()
                .body(
                    """
                    <a href="/news/one">One story</a>
                    <a href="/news/two">Two story</a>
                    """.trimIndent()
                )
                .build()
        )
        server.enqueue(
            MockResponse.Builder()
                .body(
                    """
                    <script type="application/ld+json">
                      {"datePublished":"2026-12-03T12:00:00Z"}
                    </script>
                    """.trimIndent()
                )
                .build()
        )
        server.enqueue(
            MockResponse.Builder()
                .body(
                    """
                    <script type="application/ld+json">
                      {"datePublished":"2026-12-03T13:00:00Z"}
                    </script>
                    """.trimIndent()
                )
                .build()
        )
        try {
            val language = language(server.url("/latest").toString()).copy(
                discovery = DiscoveryConfig(
                    type = DiscoveryType.Html,
                    url = server.url("/latest").toString(),
                    linkSelectors = listOf("a")
                )
            )

            val batch = ingestor().discover(source(), language)

            assertEquals(2, batch.candidates.size)
            assertEquals("2026-12-03T12:00:00Z", batch.candidates[0].pagePublishedRaw)
            assertEquals("2026-12-03T13:00:00Z", batch.candidates[1].pagePublishedRaw)
            assertEquals(3, server.requestCount)
        } finally {
            server.close()
        }
    }

    @Test
    fun `timestamp fallback skips urls that already carry a date`() = runTest {
        val server = MockWebServer()
        server.start()
        server.enqueue(
            MockResponse.Builder()
                .body("<a href='/2026/12/03/story'>A dated story</a>")
                .build()
        )
        try {
            val language = language(server.url("/latest").toString()).copy(
                discovery = DiscoveryConfig(
                    type = DiscoveryType.Html,
                    url = server.url("/latest").toString(),
                    linkSelectors = listOf("a")
                )
            )

            val batch = ingestor().discover(source(), language)

            assertEquals(1, batch.candidates.size)
            assertEquals(1, server.requestCount)
        } finally {
            server.close()
        }
    }

    @Test
    fun `thumbnail listing fills feed items that ship without an image`() = runTest {
        val server = MockWebServer()
        server.start()
        server.enqueue(
            MockResponse.Builder()
                .body(
                    feed(
                        """
                    <item><title>Rain alert</title><link>${server.url("/news/rain")}</link></item>
                    <item><title>Match result</title>
                      <link>${server.url("/sport/match")}</link></item>
                        """.trimIndent()
                    )
                )
                .build()
        )
        server.enqueue(
            MockResponse.Builder()
                .body(
                    """
                    <div class="card">
                      <a href="/news/rain"><img data-src="/img/rain.jpg"></a>
                      <h2><a href="/news/rain">Rain alert</a></h2>
                    </div>
                    """.trimIndent()
                )
                .build()
        )
        try {
            val language = language(server.url("/feed.xml").toString()).copy(
                discovery = DiscoveryConfig(
                    type = DiscoveryType.Rss,
                    url = server.url("/feed.xml").toString(),
                    thumbnailListing = ThumbnailListingConfig(
                        url = server.url("/latest").toString()
                    )
                )
            )

            val batch = ingestor().discover(source(), language)

            assertEquals(2, batch.candidates.size)
            assertEquals(
                server.url("/img/rain.jpg").toString(),
                batch.candidates.first().imageUrl
            )
            assertEquals(null, batch.candidates.last().imageUrl)
            assertEquals(2, server.requestCount)
        } finally {
            server.close()
        }
    }

    @Test
    fun `thumbnail listing is skipped when every feed item already has an image`() = runTest {
        val server = MockWebServer()
        server.start()
        server.enqueue(
            MockResponse.Builder()
                .body(
                    feed(
                        """
                    <item><title>Rain alert</title><link>${server.url("/news/rain")}</link>
                      <enclosure url="${server.url("/img/rain.jpg")}" type="image/jpeg"/>
                    </item>
                        """.trimIndent()
                    )
                )
                .build()
        )
        try {
            val language = language(server.url("/feed.xml").toString()).copy(
                discovery = DiscoveryConfig(
                    type = DiscoveryType.Rss,
                    url = server.url("/feed.xml").toString(),
                    thumbnailListing = ThumbnailListingConfig(
                        url = server.url("/latest").toString()
                    )
                )
            )

            val batch = ingestor().discover(source(), language)

            assertEquals(server.url("/img/rain.jpg").toString(), batch.candidates.first().imageUrl)
            assertEquals(1, server.requestCount)
        } finally {
            server.close()
        }
    }

    @Test
    fun `thumbnail listing failure leaves feed discovery usable`() = runTest {
        val server = MockWebServer()
        server.start()
        server.enqueue(
            MockResponse.Builder()
                .body(
                    feed(
                        """<item><title>Rain alert</title>
                        <link>${server.url("/news/rain")}</link></item>"""
                    )
                )
                .build()
        )
        server.enqueue(MockResponse.Builder().code(503).build())
        server.enqueue(MockResponse.Builder().code(503).build())
        server.enqueue(MockResponse.Builder().code(503).build())
        try {
            val language = language(server.url("/feed.xml").toString()).copy(
                discovery = DiscoveryConfig(
                    type = DiscoveryType.Rss,
                    url = server.url("/feed.xml").toString(),
                    thumbnailListing = ThumbnailListingConfig(
                        url = server.url("/latest").toString()
                    )
                )
            )

            val batch = ingestor().discover(source(), language)

            assertEquals(1, batch.candidates.size)
            assertEquals(null, batch.candidates.single().imageUrl)
        } finally {
            server.close()
        }
    }

    @Test
    fun `thumbnail page fills a feed item that ships without an image`() = runTest {
        val server = MockWebServer()
        server.start()
        server.enqueue(
            MockResponse.Builder()
                .body(
                    feed(
                        "<item><title>Heat alert</title>" +
                            "<link>${server.url("/news/heat")}</link></item>"
                    )
                )
                .build()
        )
        server.enqueue(
            MockResponse.Builder()
                .body(
                    """
                    <meta property="og:image" content="${server.url("/img/heat.jpg")}">
                    <meta property="og:image:width" content="1200">
                    """.trimIndent()
                )
                .build()
        )
        try {
            val language = language(server.url("/feed.xml").toString()).copy(
                discovery = DiscoveryConfig(
                    type = DiscoveryType.Rss,
                    url = server.url("/feed.xml").toString(),
                    thumbnailPage = true
                )
            )

            val batch = ingestor().discover(source(), language)

            assertEquals(
                server.url("/img/heat.jpg").toString(),
                batch.candidates.single().imageUrl
            )
            assertEquals(2, server.requestCount)
        } finally {
            server.close()
        }
    }

    @Test
    fun `discovery charset overrides a publisher response charset`() = runTest {
        val server = MockWebServer()
        server.start()
        val feedBody = feed(
            """
            <item>
              <title>මඩකලපුව දුම්රිය මාර්ගය</title>
              <link>${server.url("/news/story")}</link>
              <description><![CDATA[<p>පුවත් සාරාංශය</p>
                <img src="${server.url("/img/story.jpg")}">]]></description>
            </item>
            """.trimIndent()
        )
        server.enqueue(
            MockResponse.Builder()
                .addHeader("Content-Type", "application/rss+xml; charset=iso-8859-1")
                .body(feedBody)
                .build()
        )
        try {
            val language = language(server.url("/feed.xml").toString()).copy(
                discovery = DiscoveryConfig(
                    type = DiscoveryType.Rss,
                    url = server.url("/feed.xml").toString(),
                    charset = "UTF-8"
                )
            )

            val batch = ingestor().discover(source(), language)

            assertEquals(1, batch.candidates.size)
            assertEquals("මඩකලපුව දුම්රිය මාර්ගය", batch.candidates.single().title)
            assertEquals(
                server.url("/img/story.jpg").toString(),
                batch.candidates.single().imageUrl
            )
        } finally {
            server.close()
        }
    }

    @Test
    fun `thumbnail page fills at most six items in a ten story batch`() = runTest {
        val server = MockWebServer()
        server.start()
        val items = (0 until 10).joinToString("") { index ->
            "<item><title>Story $index</title>" +
                "<link>${server.url("/news/$index")}</link></item>"
        }
        server.enqueue(MockResponse.Builder().body(feed(items)).build())
        repeat(6) { index ->
            server.enqueue(
                MockResponse.Builder()
                    .body(
                        """
                        <meta property="og:image" content="${server.url("/img/$index.jpg")}">
                        <meta property="og:image:width" content="1200">
                        """.trimIndent()
                    )
                    .build()
            )
        }
        try {
            val language = language(server.url("/feed.xml").toString()).copy(
                maxItems = 10,
                discovery = DiscoveryConfig(
                    type = DiscoveryType.Rss,
                    url = server.url("/feed.xml").toString(),
                    thumbnailPage = true
                )
            )

            val batch = ingestor().discover(source(), language)

            assertEquals(10, batch.candidates.size)
            batch.candidates.take(6).forEachIndexed { index, candidate ->
                assertEquals(
                    server.url("/img/$index.jpg").toString(),
                    candidate.imageUrl
                )
            }
            assertTrue(batch.candidates.drop(6).all { it.imageUrl == null })
            assertEquals(7, server.requestCount)
        } finally {
            server.close()
        }
    }

    @Test
    fun `one page read fills a missing date and thumbnail together`() = runTest {
        val server = MockWebServer()
        server.start()
        server.enqueue(
            MockResponse.Builder()
                .body("<a href='/news/one'>One story</a>")
                .build()
        )
        server.enqueue(
            MockResponse.Builder()
                .body(
                    """
                    <meta property="og:image" content="${server.url("/img/one.jpg")}">
                    <meta property="og:image:width" content="1200">
                    <script type="application/ld+json">
                      {"datePublished":"2026-12-03T12:00:00Z"}
                    </script>
                    """.trimIndent()
                )
                .build()
        )
        try {
            val language = language(server.url("/latest").toString()).copy(
                discovery = DiscoveryConfig(
                    type = DiscoveryType.Html,
                    url = server.url("/latest").toString(),
                    linkSelectors = listOf("a"),
                    thumbnailPage = true
                )
            )

            val batch = ingestor().discover(source(), language)
            val candidate = batch.candidates.single()

            assertEquals("2026-12-03T12:00:00Z", candidate.pagePublishedRaw)
            assertEquals(server.url("/img/one.jpg").toString(), candidate.imageUrl)
            assertEquals(2, server.requestCount)
        } finally {
            server.close()
        }
    }

    private fun ingestor(
        robots: RobotsEvaluator = RobotsEvaluator { _, _ -> RobotsDecision(true, 0) },
        browser: SourceBrowserRenderer? = null,
        client: OkHttpClient = OkHttpClient.Builder().build()
    ): SourceIngestor {
        val gate = RequestGate(minimumHostSpacingMillis = 0, wait = {})
        return SourceIngestor(HttpFetcher(client, gate, retryDelay = {}), robots, browser)
    }

    private fun source() = SourceConfig(id = "news-example", name = "News Example", revision = 1)

    private fun language(url: String) = SourceLanguage(
        language = "en",
        discovery = DiscoveryConfig(type = DiscoveryType.Rss, url = url)
    )

    private fun feed(items: String) = """
        <rss version="2.0"><channel><title>Example</title>$items</channel></rss>
    """.trimIndent()
}
