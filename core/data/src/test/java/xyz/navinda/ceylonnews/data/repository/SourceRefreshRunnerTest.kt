package xyz.navinda.ceylonnews.data.repository

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttp
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.db.CnDatabase
import xyz.navinda.ceylonnews.data.model.ArticleEntity
import xyz.navinda.ceylonnews.data.time.Clock
import xyz.navinda.ceylonnews.ingest.config.DiscoveryConfig
import xyz.navinda.ceylonnews.ingest.config.DiscoveryType
import xyz.navinda.ceylonnews.ingest.config.SourceConfig
import xyz.navinda.ceylonnews.ingest.config.SourceLanguage
import xyz.navinda.ceylonnews.ingest.discovery.SourceBrowserRenderer
import xyz.navinda.ceylonnews.ingest.discovery.SourceIngestor
import xyz.navinda.ceylonnews.ingest.http.HttpFetcher
import xyz.navinda.ceylonnews.ingest.http.RequestGate
import xyz.navinda.ceylonnews.ingest.http.RobotsDecision
import xyz.navinda.ceylonnews.ingest.http.RobotsEvaluator

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class SourceRefreshRunnerTest {
    private lateinit var database: CnDatabase

    @Before
    fun setUp() {
        OkHttp.initialize(ApplicationProvider.getApplicationContext())
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            CnDatabase::class.java
        ).setDriver(BundledSQLiteDriver()).build()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `source rows and response validators commit together`() = runTest {
        val server = MockWebServer()
        server.start()
        server.enqueue(
            MockResponse.Builder()
                .addHeader("ETag", "feed-v1")
                .body(
                    """
                    <rss version="2.0"><channel><title>Example</title>
                      <item><title>Example publisher headline</title>
                        <link>${server.url("/story")}</link>
                      </item>
                    </channel></rss>
                    """.trimIndent()
                )
                .build()
        )
        try {
            val source = source(server.url("/feed.xml").toString())
            val result = runner(ingestor()).refresh(
                source,
                source.languages.single(),
                foreground = false,
                force = true,
                budget = budget()
            )

            assertNull(result.failure)
            assertEquals(1, database.articleDao().count())
            assertEquals("feed-v1", database.sourceStateDao().get("example", "en")?.etag)
            assertNull(database.sourceStateDao().get("example", "en")?.leaseOwner)
        } finally {
            server.close()
        }
    }

    @Test
    fun `discovery only stores summaries without requesting bodies`() = runTest {
        val server = MockWebServer()
        server.start()
        server.enqueue(
            MockResponse.Builder()
                .body(
                    """
                    <rss version="2.0"><channel><title>Example</title>
                      <item><title>Example publisher headline</title>
                        <link>${server.url("/story")}</link>
                      </item>
                    </channel></rss>
                    """.trimIndent()
                )
                .build()
        )
        try {
            val source = source(server.url("/feed.xml").toString(), headItems = 1)
            val result = runner(ingestor()).refresh(
                source,
                source.languages.single(),
                foreground = true,
                force = true,
                budget = RefreshBudget(1, 1_048_576, 0, 0),
                includeBodies = false
            )

            assertNull(result.failure)
            assertEquals(1, database.articleDao().count())
            assertEquals(1, server.requestCount)
            val article = database.articleDao().latest("en", 1).single()
            assertNull(database.articleContentDao().byArticleId(article.id))
        } finally {
            server.close()
        }
    }

    @Test
    fun `a later card title fills an existing blank summary`() = runTest {
        val article = ArticleEntity(
            id = "story",
            sourceId = "example",
            sourceName = "Example",
            title = "",
            url = "https://example.test/story",
            language = "en",
            ingestedAt = NOW,
            excerpt = null,
            imageUrl = null,
            imageWidth = null,
            imageHeight = null,
            fetchedAt = NOW
        )
        val store = ArticleStore(database)
        store.storeSummary(article, listOf(article.url))

        store.fillMissingTitle(article.id, "  Heavy rain alert  ", NOW + 1)

        assertEquals("Heavy rain alert", database.articleDao().byId(article.id)?.title)
    }

    @Test
    fun `a later thumbnail fills an existing blank summary`() = runTest {
        val article = ArticleEntity(
            id = "story",
            sourceId = "example",
            sourceName = "Example",
            title = "Heavy rain alert",
            url = "https://example.test/story",
            language = "en",
            ingestedAt = NOW,
            excerpt = null,
            imageUrl = null,
            imageWidth = null,
            imageHeight = null,
            fetchedAt = NOW
        )
        val store = ArticleStore(database)
        store.storeSummary(article, listOf(article.url))

        store.fillMissingImage(article.id, "https://example.test/rain.jpg", NOW + 1)
        store.fillMissingImage(article.id, "https://example.test/other.jpg", NOW + 2)

        assertEquals(
            "https://example.test/rain.jpg",
            database.articleDao().byId(article.id)?.imageUrl
        )
    }

    @Test
    fun `cancellation releases the durable source lease`() = runTest {
        val browser = SourceBrowserRenderer { _ ->
            throw CancellationException("test cancellation")
        }
        val source = source("https://example.test/feed.xml", browser = true)
        val runner = runner(ingestor(browser))

        try {
            runner.refresh(
                source,
                source.languages.single(),
                foreground = true,
                force = true,
                budget = budget()
            )
            throw AssertionError("Expected cancellation")
        } catch (_: CancellationException) {
            val owner = withContext(NonCancellable) {
                database.sourceStateDao().get("example", "en")?.leaseOwner
            }
            assertNull(owner)
        }
    }

    @Test
    fun `an empty feed after a productive refresh keeps the previous head`() = runTest {
        val server = MockWebServer()
        server.start()
        val feed = { title: String, item: String ->
            """
            <rss version="2.0"><channel><title>$title</title>$item</channel></rss>
            """.trimIndent()
        }
        server.enqueue(
            MockResponse.Builder()
                .body(
                    feed(
                        "Example",
                        "<item><title>Publisher headline</title>" +
                            "<link>${server.url("/story")}</link></item>"
                    )
                )
                .build()
        )
        server.enqueue(MockResponse.Builder().body(feed("Example", "")).build())
        try {
            val source = source(server.url("/feed.xml").toString())
            val first = runner(ingestor()).refresh(
                source,
                source.languages.single(),
                foreground = false,
                force = true,
                budget = budget()
            )
            assertNull(first.failure)

            val second = runner(ingestor()).refresh(
                source,
                source.languages.single(),
                foreground = false,
                force = true,
                budget = budget()
            )

            assertNotNull(second.failure)
            assertEquals(1, database.articleDao().count())
            assertNotNull(database.sourceStateDao().get("example", "en")?.headUrls)
        } finally {
            server.close()
        }
    }

    private fun runner(ingestor: SourceIngestor) = SourceRefreshRunner(
        database,
        ingestor,
        ArticleStore(database),
        IngestGeneration(),
        Clock { NOW }
    )

    private fun ingestor(browser: SourceBrowserRenderer? = null): SourceIngestor {
        val client = OkHttpClient()
        val gate = RequestGate(minimumHostSpacingMillis = 0, wait = {})
        return SourceIngestor(
            HttpFetcher(client, gate, retryDelay = {}),
            RobotsEvaluator { _, _ -> RobotsDecision(true, 0) },
            browser
        )
    }

    private fun source(
        url: String,
        browser: Boolean = false,
        headItems: Int = 0
    ) = SourceConfig(
        id = "example",
        name = "Example",
        revision = 1,
        languages = listOf(
            SourceLanguage(
                language = "en",
                headItems = headItems,
                discovery = DiscoveryConfig(DiscoveryType.Rss, url, browser)
            )
        )
    )

    private fun budget() = RefreshBudget(0, 0, 0, 0)

    private companion object {
        const val NOW = 1_800_000_000_000L
    }
}
