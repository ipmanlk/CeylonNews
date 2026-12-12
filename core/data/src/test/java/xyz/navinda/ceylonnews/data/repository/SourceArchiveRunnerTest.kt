package xyz.navinda.ceylonnews.data.repository

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.net.InetAddress
import java.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Dns
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.db.CnDatabase
import xyz.navinda.ceylonnews.data.time.Clock
import xyz.navinda.ceylonnews.ingest.config.ArchiveConfig
import xyz.navinda.ceylonnews.ingest.config.ArchiveType
import xyz.navinda.ceylonnews.ingest.config.DiscoveryConfig
import xyz.navinda.ceylonnews.ingest.config.DiscoveryType
import xyz.navinda.ceylonnews.ingest.config.ItemConfig
import xyz.navinda.ceylonnews.ingest.config.SourceConfig
import xyz.navinda.ceylonnews.ingest.config.SourceLanguage
import xyz.navinda.ceylonnews.ingest.discovery.SourceIngestor
import xyz.navinda.ceylonnews.ingest.http.HttpFetcher
import xyz.navinda.ceylonnews.ingest.http.RequestGate
import xyz.navinda.ceylonnews.ingest.http.RobotsDecision
import xyz.navinda.ceylonnews.ingest.http.RobotsEvaluator

/** Proves an archive page becomes summary rows without bodies or duplicate work. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class SourceArchiveRunnerTest {
    private lateinit var database: CnDatabase
    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            CnDatabase::class.java
        ).setDriver(BundledSQLiteDriver()).build()
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.close()
        database.close()
    }

    @Test
    fun `depth page stores archive provenance and a cursor`() = runTest {
        server.enqueue(
            MockResponse.Builder().body(
                """
                [{
                  "date_gmt": "2026-12-01T10:00:00",
                  "link": "https://news.example.com/one",
                  "title": {"rendered": "One"},
                  "excerpt": {"rendered": "<p>First</p>"}
                }, {
                  "date_gmt": "2026-11-30T09:00:00",
                  "link": "https://news.example.com/two",
                  "title": {"rendered": "Two"},
                  "excerpt": {"rendered": "<p>Second</p>"}
                }]
                """.trimIndent()
            ).build()
        )
        val runner = runner()
        val source = source()
        val language = source.languages.single()

        val result = runner.archive(source, language, ArchiveReason.Depth, foreground = true)

        val stateAfter = database.sourceStateDao().get("news-example", "en")
        assertEquals(
            "inserted=${result.inserted} stop=${result.stop} error=${stateAfter?.lastError}",
            2,
            result.inserted
        )
        val rows = database.articleDao().feed().first()
        assertEquals(2, rows.size)
        assertTrue(rows.all { it.discoveredVia == "archive" })
        assertTrue(rows.all { it.state == "summary" })
        assertTrue(database.articleDao().needingContent("en", 10).isEmpty())
        val state = database.sourceStateDao().get("news-example", "en")
        assertNotNull(state?.depthCursorAt)
        assertEquals("2026-11-30T09:00:00Z", state?.depthToken)
    }

    @Test
    fun `offset REST page stores summaries and advances its zero based cursor`() = runTest {
        server.enqueue(
            MockResponse.Builder().body(
                """
                {
                  "postResponseDto": [{
                    "date_gmt": "2026-12-01T10:00:00.000Z",
                    "post_url": "2026/12/01/older-story",
                    "title": {"rendered": "Older story"},
                    "excerpt": {"rendered": "<p>Archive excerpt</p>"},
                    "images": {"post_thumb": "https://news.example.com/older.jpg"}
                  }]
                }
                """.trimIndent()
            ).build()
        )
        val source = offsetRestSource()
        val language = source.languages.single()

        val result = runner().archive(source, language, ArchiveReason.Depth, foreground = true)

        assertEquals(1, result.inserted)
        val request = server.takeRequest()
        assertEquals("/post/PostPagination/0/10/", request.url.encodedPath)
        val row = database.articleDao().feed().first().single()
        assertEquals("archive", row.discoveredVia)
        assertEquals("summary", row.state)
        assertEquals(
            "https://news.example.com/sinhala/2026/12/01/older-story",
            row.url
        )
        assertEquals("https://news.example.com/older.jpg", row.imageUrl)
        val state = database.sourceStateDao().get("news-example", "si")
        assertEquals("1", state?.depthToken)
    }

    @Test
    fun `listing archive keeps the card date`() = runTest {
        server.enqueue(
            MockResponse.Builder().body(
                """
                <div class="card">
                  <a href="https://news.example.com/old">Old story</a>
                  <time datetime="2026-11-01T10:00:00Z">November 1</time>
                </div>
                """.trimIndent()
            ).build()
        )
        val source = listingSource()

        val result = runner().archive(
            source,
            source.languages.single(),
            ArchiveReason.Depth,
            foreground = true
        )

        assertEquals(1, result.inserted)
        val row = database.articleDao().feed().first().single()
        assertEquals(Instant.parse("2026-11-01T10:00:00Z").toEpochMilli(), row.publishedAt)
    }

    @Test
    fun `a repeated page is not rewritten`() = runTest {
        val body = """
            [{
              "date_gmt": "2026-12-01T10:00:00",
              "link": "https://news.example.com/one",
              "title": {"rendered": "One"},
              "excerpt": {"rendered": "<p>First</p>"}
            }]
        """.trimIndent()
        server.enqueue(MockResponse.Builder().body(body).build())
        server.enqueue(MockResponse.Builder().body(body).build())
        val runner = runner()
        val source = source()
        val language = source.languages.single()

        val first = runner.archive(source, language, ArchiveReason.Depth, foreground = true)
        val second = runner.archive(source, language, ArchiveReason.Depth, foreground = true)

        assertEquals(1, first.inserted)
        assertEquals(0, second.inserted)
        assertEquals(1, database.articleDao().feed().first().size)
    }

    private fun runner(): SourceArchiveRunner {
        val client = OkHttpClient.Builder()
            .dns(Dns { listOf(InetAddress.getByName("127.0.0.1")) })
            .build()
        val gate = RequestGate(minimumHostSpacingMillis = 0, wait = {})
        val ingestor = SourceIngestor(
            HttpFetcher(client, gate, retryDelay = {}),
            RobotsEvaluator { _, _ -> RobotsDecision(true, 0) }
        )
        return SourceArchiveRunner(
            database,
            ingestor,
            ArticleStore(database),
            IngestGeneration(),
            Clock { NOW }
        )
    }

    private fun source(): SourceConfig {
        val archiveUrl = server.url("/wp-json/wp/v2/posts")
            .newBuilder()
            .host("news.example.com")
            .build()
            .toString()
        return SourceConfig(
            id = "news-example",
            name = "News Example",
            revision = 1,
            languages = listOf(
                SourceLanguage(
                    language = "en",
                    discovery = DiscoveryConfig(
                        type = DiscoveryType.Rss,
                        url = "https://news.example.com/feed/"
                    ),
                    archive = ArchiveConfig(
                        type = ArchiveType.WordPressRest,
                        url = archiveUrl,
                        pageSize = 50
                    )
                )
            )
        )
    }

    private fun listingSource(): SourceConfig {
        val archiveUrl = server.url("/topics?page=2")
            .newBuilder()
            .host("news.example.com")
            .build()
            .toString()
        return SourceConfig(
            id = "news-example",
            name = "News Example",
            revision = 1,
            languages = listOf(
                SourceLanguage(
                    language = "en",
                    discovery = DiscoveryConfig(
                        type = DiscoveryType.Html,
                        url = "https://news.example.com/topics",
                        linkSelectors = listOf("a"),
                        item = ItemConfig(
                            timestampSelector = "time",
                            timestampAttribute = "datetime"
                        )
                    ),
                    archive = ArchiveConfig(
                        type = ArchiveType.ListingPage,
                        url = archiveUrl,
                        param = "page",
                        firstPage = 2,
                        path = "/topics"
                    )
                )
            )
        )
    }

    private fun offsetRestSource(): SourceConfig {
        val archiveUrl = server.url("/")
            .newBuilder()
            .host("news.example.com")
            .build()
            .toString()
        return SourceConfig(
            id = "news-example",
            name = "News Example",
            revision = 1,
            languages = listOf(
                SourceLanguage(
                    language = "si",
                    discovery = DiscoveryConfig(
                        type = DiscoveryType.Html,
                        url = "https://news.example.com/sinhala/latest-news"
                    ),
                    archive = ArchiveConfig(
                        type = ArchiveType.OffsetRest,
                        url = archiveUrl,
                        path = "/post/PostPagination/{page}/{page_size}/",
                        pageSize = 10,
                        firstPage = 0
                    )
                )
            )
        )
    }

    private companion object {
        val NOW = Instant.parse("2026-12-05T12:00:00Z").toEpochMilli()
    }
}
