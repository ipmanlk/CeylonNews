package xyz.navinda.ceylonnews.ingest.discovery

import java.net.InetAddress
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Dns
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.config.ArchiveConfig
import xyz.navinda.ceylonnews.ingest.config.ArchiveType
import xyz.navinda.ceylonnews.ingest.config.DiscoveryConfig
import xyz.navinda.ceylonnews.ingest.config.DiscoveryType
import xyz.navinda.ceylonnews.ingest.config.SourceConfig
import xyz.navinda.ceylonnews.ingest.config.SourceLanguage
import xyz.navinda.ceylonnews.ingest.http.HttpFetcher
import xyz.navinda.ceylonnews.ingest.http.RequestGate
import xyz.navinda.ceylonnews.ingest.http.RobotsDecision
import xyz.navinda.ceylonnews.ingest.http.RobotsEvaluator

class ArchiveDiscoveryTest {
    @Test
    fun `feed paging requests the next page and reports new rows`() = runTest {
        val server = MockWebServer()
        server.start()
        server.enqueue(
            MockResponse.Builder().body(
                """
                <rss version="2.0"><channel><title>Example</title>
                  <item><title>Two</title><link>https://news.example.com/two</link>
                    <pubDate>Thu, 03 Dec 2026 10:00:00 GMT</pubDate></item>
                  <item><title>Three</title><link>https://news.example.com/three</link>
                    <pubDate>Thu, 03 Dec 2026 09:00:00 GMT</pubDate></item>
                </channel></rss>
                """.trimIndent()
            ).build()
        )
        try {
            val base = server.url("/feed")
                .newBuilder()
                .host("news.example.com")
                .build()
                .toString()
            val language = language(
                base,
                ArchiveConfig(
                    type = ArchiveType.FeedPage,
                    url = base,
                    param = "paged",
                    firstPage = 2
                )
            )
            val known = setOf("https://news.example.com/two")
            val page = ingestor().discoverArchivePage(
                source(),
                language,
                ArchiveCursor(null, NOW),
                known,
                NOW
            )

            assertEquals(2, page.candidates.size)
            assertEquals(1, page.newCandidates)
            assertEquals("3", page.nextToken)
            val request = server.takeRequest()
            assertTrue(request.url.toString().contains("paged=2"))
        } finally {
            server.close()
        }
    }

    @Test
    fun `wordpress rest parses rendered fields and includes timestamp ties`() = runTest {
        val server = MockWebServer()
        server.start()
        server.enqueue(
            MockResponse.Builder().body(
                """
                [{
                  "date_gmt": "2026-12-01T10:00:00",
                  "link": "https://news.example.com/older",
                  "title": {"rendered": "Hello &amp; bye"},
                  "excerpt": {"rendered": "<p>Summary text</p>"}
                }]
                """.trimIndent()
            ).build()
        )
        try {
            val base = server.url("/wp-json/wp/v2/posts")
                .newBuilder()
                .host("news.example.com")
                .build()
                .toString()
            val language = language(
                base,
                ArchiveConfig(
                    type = ArchiveType.WordPressRest,
                    url = base,
                    pageSize = 50
                )
            )
            val page = ingestor().discoverArchivePage(
                source(),
                language,
                ArchiveCursor("2026-12-05T00:00:00", NOW),
                emptySet(),
                NOW
            )

            assertEquals(1, page.candidates.size)
            assertEquals("Hello & bye", page.candidates.single().title)
            assertEquals("Summary text", page.candidates.single().excerpt)
            assertEquals("2026-12-01T10:00:00Z", page.nextToken)
            val url = server.takeRequest().url.toString()
            assertTrue(url, url.contains("before=2026-12-05T00%3A00%3A01Z"))
            assertTrue(url, url.contains("per_page=50"))
        } finally {
            server.close()
        }
    }

    @Test
    fun `offset REST parses posts and advances its page token`() = runTest {
        val server = MockWebServer()
        server.start()
        server.enqueue(
            MockResponse.Builder().body(
                """
                {
                  "rowCount": 100,
                  "postResponseDto": [{
                    "date_gmt": "2026-12-01T10:00:00.000Z",
                    "post_url": "2026/12/01/older-story",
                    "title": {"rendered": "Hello &amp; bye"},
                    "excerpt": {"rendered": "<p>Summary text</p>"},
                    "images": {"post_thumb": "https://cdn.news.example.com/older.jpg"}
                  }]
                }
                """.trimIndent()
            ).build()
        )
        try {
            val api = server.url("/")
                .newBuilder()
                .host("api.news.example.com")
                .build()
                .toString()
            val listing = "https://www.news.example.com/sinhala/latest-news"
            val language = SourceLanguage(
                language = "si",
                discovery = DiscoveryConfig(type = DiscoveryType.Html, url = listing),
                archive = ArchiveConfig(
                    type = ArchiveType.OffsetRest,
                    url = api,
                    path = "/post/PostPagination/{page}/{page_size}/",
                    pageSize = 10,
                    firstPage = 0
                )
            )
            val page = ingestor().discoverArchivePage(
                source(),
                language,
                ArchiveCursor(null, NOW),
                emptySet(),
                NOW
            )

            assertEquals(1, page.candidates.size)
            assertEquals(
                "https://www.news.example.com/sinhala/2026/12/01/older-story",
                page.candidates.single().url
            )
            assertEquals("Hello & bye", page.candidates.single().title)
            assertEquals("Summary text", page.candidates.single().excerpt)
            assertEquals(
                "https://cdn.news.example.com/older.jpg",
                page.candidates.single().imageUrl
            )
            assertEquals("2026-12-01T10:00:00.000Z", page.candidates.single().feedPublishedRaw)
            assertEquals("1", page.nextToken)
            assertTrue(server.takeRequest().url.encodedPath.contains("/post/PostPagination/0/10/"))
        } finally {
            server.close()
        }
    }

    @Test
    fun `offset REST normalizes encoded URLs before checking known stories`() = runTest {
        val server = MockWebServer()
        server.start()
        server.enqueue(
            MockResponse.Builder().body(
                """
                {"postResponseDto":[{
                  "post_url":"older/%e0%b6%b4",
                  "title":{"rendered":"Older story"}
                }]}
                """.trimIndent()
            ).build()
        )
        try {
            val api = server.url("/")
                .newBuilder()
                .host("api.news.example.com")
                .build()
                .toString()
            val listing = "https://www.news.example.com/sinhala/latest-news"
            val language = SourceLanguage(
                language = "si",
                discovery = DiscoveryConfig(type = DiscoveryType.Html, url = listing),
                archive = ArchiveConfig(
                    type = ArchiveType.OffsetRest,
                    url = api,
                    path = "/post/PostPagination/{page}/{page_size}/",
                    pageSize = 10,
                    firstPage = 0
                )
            )
            val knownUrl = java.net.URI(
                "https://www.news.example.com/sinhala/older/ප"
            ).toASCIIString()
            val page = ingestor().discoverArchivePage(
                source(),
                language,
                ArchiveCursor(null, NOW),
                setOf(knownUrl),
                NOW
            )

            assertEquals(knownUrl, page.candidates.single().url)
            assertEquals(0, page.newCandidates)
        } finally {
            server.close()
        }
    }

    @Test
    fun `a page that only repeats known urls is reported as empty`() = runTest {
        val server = MockWebServer()
        server.start()
        server.enqueue(
            MockResponse.Builder().body(
                """
                <rss version="2.0"><channel><title>Example</title>
                  <item><title>One</title><link>https://news.example.com/one</link></item>
                </channel></rss>
                """.trimIndent()
            ).build()
        )
        try {
            val base = server.url("/feed").newBuilder().host("news.example.com").build().toString()
            val language = language(
                base,
                ArchiveConfig(type = ArchiveType.FeedPage, url = base, param = "paged")
            )
            val page = ingestor().discoverArchivePage(
                source(),
                language,
                ArchiveCursor("2", NOW),
                setOf("https://news.example.com/one"),
                NOW
            )

            assertEquals(0, page.newCandidates)
        } finally {
            server.close()
        }
    }

    private fun ingestor(client: OkHttpClient = testClient()): SourceIngestor {
        val gate = RequestGate(minimumHostSpacingMillis = 0, wait = {})
        return SourceIngestor(
            HttpFetcher(client, gate, retryDelay = {}),
            RobotsEvaluator { _, _ -> RobotsDecision(true, 0) }
        )
    }

    private fun testClient() = OkHttpClient.Builder()
        .dns(Dns { listOf(InetAddress.getByName("127.0.0.1")) })
        .build()

    private fun source() = SourceConfig(id = "news-example", name = "News Example", revision = 1)

    private fun language(url: String, archive: ArchiveConfig) = SourceLanguage(
        language = "en",
        discovery = DiscoveryConfig(type = DiscoveryType.Rss, url = url),
        archive = archive
    )

    private companion object {
        const val NOW = 1_800_000_000_000L
    }
}
