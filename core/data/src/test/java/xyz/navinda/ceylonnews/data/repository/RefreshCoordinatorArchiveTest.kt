package xyz.navinda.ceylonnews.data.repository

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.net.InetAddress
import java.time.Instant
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.Dns
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.db.CnDatabase
import xyz.navinda.ceylonnews.data.settings.SettingsRepository
import xyz.navinda.ceylonnews.data.source.SourceBundleProvider
import xyz.navinda.ceylonnews.data.time.Clock
import xyz.navinda.ceylonnews.ingest.config.ArchiveConfig
import xyz.navinda.ceylonnews.ingest.config.ArchiveType
import xyz.navinda.ceylonnews.ingest.config.DiscoveryConfig
import xyz.navinda.ceylonnews.ingest.config.DiscoveryType
import xyz.navinda.ceylonnews.ingest.config.SourceBundle
import xyz.navinda.ceylonnews.ingest.config.SourceConfig
import xyz.navinda.ceylonnews.ingest.config.SourceLanguage
import xyz.navinda.ceylonnews.ingest.discovery.SourceIngestor
import xyz.navinda.ceylonnews.ingest.http.HttpFetcher
import xyz.navinda.ceylonnews.ingest.http.RequestGate
import xyz.navinda.ceylonnews.ingest.http.RobotsDecision
import xyz.navinda.ceylonnews.ingest.http.RobotsEvaluator

/** Proves one archive pass rotates publishers and stops once depth is spent. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class RefreshCoordinatorArchiveTest {
    private lateinit var database: CnDatabase
    private lateinit var server: MockWebServer
    private lateinit var settingsFile: File

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            CnDatabase::class.java
        ).setDriver(BundledSQLiteDriver()).build()
        server = MockWebServer()
        settingsFile = File.createTempFile("cn-archive-settings", ".preferences_pb").apply {
            delete()
        }
        server.start()
    }

    @After
    fun tearDown() {
        server.close()
        database.close()
        settingsFile.delete()
    }

    @Test
    fun `one pass reads max sources and rotates on the next pass`() = runTest {
        val requested = AtomicInteger()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val index = requested.incrementAndGet()
                return MockResponse.Builder().body(post(index)).build()
            }
        }
        val coordinator =
            coordinator(
                listOf(
                    source("a", maxPages = 1),
                    source("b", maxPages = 1),
                    source("c", maxPages = 1)
                )
            )

        val first = coordinator.archive(
            language = "en",
            reason = ArchiveReason.Depth,
            foreground = true,
            maxPages = 5,
            maxSources = 2
        ).getOrThrow()

        assertEquals(2, first.sourcesVisited)
        assertEquals(2, first.inserted)
        assertFalse(first.exhausted)
        assertEquals(2, requested.get())

        val second = coordinator.archive(
            language = "en",
            reason = ArchiveReason.Depth,
            foreground = true,
            maxPages = 5,
            maxSources = 2
        ).getOrThrow()

        assertEquals(2, second.sourcesVisited)
        assertEquals(2, second.inserted)
        assertFalse(second.exhausted)
        val perSource = database.articleDao().feed().first().groupingBy { it.sourceId }.eachCount()
        assertEquals(1, perSource["c"])
        assertEquals(2, perSource["a"])
    }

    @Test
    fun `two empty pages mark the source depth exhausted`() = runTest {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                MockResponse.Builder().body("[]").build()
        }
        val coordinator = coordinator(listOf(source("a", maxPages = 2)))

        val report = coordinator.archive(
            language = "en",
            reason = ArchiveReason.Depth,
            foreground = true,
            maxPages = 5
        ).getOrThrow()

        assertEquals(0, report.inserted)
        assertTrue(report.exhausted)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `the daily quota counts each archive page attempt`() = runTest {
        val requested = AtomicInteger()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val index = requested.incrementAndGet()
                return MockResponse.Builder().body(post(index)).build()
            }
        }
        val coordinator = coordinator(listOf(source("a", maxPages = 40)))

        val first = coordinator.archive(
            language = "en",
            reason = ArchiveReason.Depth,
            foreground = true,
            maxPages = 40
        ).getOrThrow()

        assertEquals(1, first.sourcesVisited)
        assertEquals(30, requested.get())

        val second = coordinator.archive(
            language = "en",
            reason = ArchiveReason.Depth,
            foreground = true,
            maxPages = 40
        ).getOrThrow()

        assertEquals(0, second.sourcesVisited)
        assertEquals(1, second.sourcesSkipped)
        assertEquals(30, requested.get())
    }

    private fun source(id: String, maxPages: Int): SourceConfig {
        val archiveUrl = server.url("/wp-json/wp/v2/posts")
            .newBuilder()
            .host("news.example.com")
            .build()
            .toString()
        return SourceConfig(
            id = id,
            name = "Source $id",
            revision = 1,
            languages = listOf(
                SourceLanguage(
                    language = "en",
                    discovery = DiscoveryConfig(
                        type = DiscoveryType.Rss,
                        url = "https://news.example.com/$id/feed/"
                    ),
                    archive = ArchiveConfig(
                        type = ArchiveType.WordPressRest,
                        url = archiveUrl,
                        pageSize = 50,
                        maxPagesPerRun = maxPages
                    )
                )
            )
        )
    }

    private fun coordinator(sources: List<SourceConfig>): RefreshCoordinator {
        val client = OkHttpClient.Builder()
            .dns(Dns { listOf(InetAddress.getByName("127.0.0.1")) })
            .build()
        val gate = RequestGate(minimumHostSpacingMillis = 0, wait = {})
        val ingestor = SourceIngestor(
            HttpFetcher(client, gate, retryDelay = {}),
            RobotsEvaluator { _, _ -> RobotsDecision(true, 0) }
        )
        val articleStore = ArticleStore(database)
        val generation = IngestGeneration()
        val clock = Clock { NOW }
        val dataStore = PreferenceDataStoreFactory.create(produceFile = { settingsFile })
        val bundle = SourceBundle(sources = sources)
        return RefreshCoordinator(
            sourceRepository = SourceRepository(
                clock,
                object : SourceBundleProvider {
                    override suspend fun active(): SourceBundle = bundle

                    override suspend fun update(force: Boolean): Result<Boolean> =
                        Result.success(false)

                    override suspend fun reset(): Result<SourceBundle> =
                        Result.success(bundle)
                }
            ),
            sourceRunner = SourceRefreshRunner(database, ingestor, articleStore, generation, clock),
            archiveRunner = SourceArchiveRunner(
                database,
                ingestor,
                articleStore,
                generation,
                clock
            ),
            database = database,
            settings = SettingsRepository(dataStore),
            clock = clock
        )
    }

    private fun post(index: Int): String = """
        [{
          "date_gmt": "2026-11-${index.toString().padStart(2, '0')}T10:00:00",
          "link": "https://news.example.com/post-$index",
          "title": {"rendered": "Post $index"},
          "excerpt": {"rendered": "<p>Excerpt $index</p>"}
        }]
    """.trimIndent()

    private companion object {
        val NOW = Instant.parse("2026-12-08T12:00:00Z").toEpochMilli()
    }
}
