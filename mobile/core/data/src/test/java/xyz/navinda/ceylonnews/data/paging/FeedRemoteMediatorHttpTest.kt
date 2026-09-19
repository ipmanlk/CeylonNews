package xyz.navinda.ceylonnews.data.paging

import androidx.paging.ExperimentalPagingApi
import androidx.paging.LoadType
import androidx.paging.PagingConfig
import androidx.paging.PagingState
import androidx.room3.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Cache
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.db.CnDatabase
import xyz.navinda.ceylonnews.data.db.FeedItem
import xyz.navinda.ceylonnews.data.network.CeylonNewsApi
import xyz.navinda.ceylonnews.data.network.CnApiClient
import xyz.navinda.ceylonnews.data.time.Clock

/**
 * The refresh path over real HTTP: a conditional refresh that gets 304 keeps the
 * rows already in Room instead of clearing or duplicating them.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
@OptIn(ExperimentalPagingApi::class)
class FeedRemoteMediatorHttpTest {
    private lateinit var server: MockWebServer
    private lateinit var database: CnDatabase
    private lateinit var cache: Cache
    private lateinit var cacheDir: File

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        cacheDir = Files.createTempDirectory("cn-http-cache").toFile()
        cache = Cache(cacheDir, 10L * 1024 * 1024)
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            CnDatabase::class.java
        ).setDriver(AndroidSQLiteDriver()).build()
    }

    @After
    fun tearDown() {
        database.close()
        server.close()
        cache.close()
        cacheDir.deleteRecursively()
    }

    @Test
    fun `a 304 refresh keeps the rows`() = runTest {
        server.enqueue(
            envelopeResponse()
                .addHeader("ETag", "\"v1\"")
                .addHeader("Cache-Control", "public, max-age=60")
                .build()
        )
        val api = CnApiClient.create(server.url("/").toString(), "CeylonNews/test", cache)
        val mediator = mediator(api)

        mediator.load(LoadType.REFRESH, pagingState())

        assertEquals(2, database.articleDao().count())
        server.takeRequest()

        server.enqueue(MockResponse.Builder().code(304).addHeader("ETag", "\"v1\"").build())
        mediator.load(LoadType.REFRESH, pagingState())

        assertEquals(2, database.articleDao().count())
        assertEquals("no-cache", server.takeRequest().headers["Cache-Control"])
    }

    private fun mediator(api: CeylonNewsApi) = FeedRemoteMediator(
        api = api,
        database = database,
        clock = Clock { 1_000L },
        listKey = "feed:en:x",
        language = "en",
        sourceIds = emptyList()
    )

    private fun pagingState() = PagingState<Int, FeedItem>(
        pages = emptyList(),
        anchorPosition = null,
        config = PagingConfig(pageSize = 10),
        leadingPlaceholderCount = 0
    )

    private fun envelopeResponse() = MockResponse.Builder()
        .code(200)
        .addHeader("Content-Type", "application/json")
        .body(
            """
            {"items":[
              {"id":"1","source":{"id":"s","name":"Source"},"title":"One",
               "url":"https://example.test/1","language":"en","ingested_at":"2026-09-13T04:35:12Z"},
              {"id":"2","source":{"id":"s","name":"Source"},"title":"Two",
               "url":"https://example.test/2","language":"en","ingested_at":"2026-09-13T04:36:12Z"}
            ],"next_cursor":null,"has_more":false}
            """.trimIndent()
        )
}
