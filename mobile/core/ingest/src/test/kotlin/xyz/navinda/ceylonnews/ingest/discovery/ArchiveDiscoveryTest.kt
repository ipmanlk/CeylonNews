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
                ArchiveCursor(null, System.currentTimeMillis()),
                known,
                System.currentTimeMillis()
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
                ArchiveCursor("2026-12-05T00:00:00", System.currentTimeMillis()),
                emptySet(),
                System.currentTimeMillis()
            )

            assertEquals(1, page.candidates.size)
            assertEquals("Hello & bye", page.candidates.single().title)
            assertEquals("Summary text", page.candidates.single().excerpt)
            assertEquals("2026-12-01T10:00:00", page.nextToken)
            val url = server.takeRequest().url.toString()
            assertTrue(url, url.contains("before=2026-12-05T00%3A00%3A01Z"))
            assertTrue(url, url.contains("per_page=50"))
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
                ArchiveCursor("2", System.currentTimeMillis()),
                setOf("https://news.example.com/one"),
                System.currentTimeMillis()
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
}
