package xyz.navinda.ceylonnews.data.paging

import androidx.paging.LoadType
import androidx.paging.PagingConfig
import androidx.paging.PagingState
import androidx.paging.RemoteMediator
import androidx.paging.RemoteMediator.MediatorResult
import androidx.room3.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.db.CnDatabase
import xyz.navinda.ceylonnews.data.db.FeedItem
import xyz.navinda.ceylonnews.data.db.entity.ArticleEntity
import xyz.navinda.ceylonnews.data.network.ApiError
import xyz.navinda.ceylonnews.data.network.dto.ArticleDto
import xyz.navinda.ceylonnews.data.network.dto.ListEnvelope
import xyz.navinda.ceylonnews.data.network.dto.SourceRefDto
import xyz.navinda.ceylonnews.data.time.Clock

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
@OptIn(androidx.paging.ExperimentalPagingApi::class)
class FeedRemoteMediatorTest {
    private lateinit var database: CnDatabase

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            CnDatabase::class.java
        ).setDriver(AndroidSQLiteDriver()).build()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `initialize refreshes when the list has no freshness row`() = runTest {
        val mediator = mediator(FakeCeylonNewsApi(), now = 1_000L)

        assertEquals(RemoteMediator.InitializeAction.LAUNCH_INITIAL_REFRESH, mediator.initialize())
    }

    @Test
    fun `initialize skips a refresh inside the freshness window`() = runTest {
        database.feedMetaDao().upsert(
            xyz.navinda.ceylonnews.data.db.entity.FeedMetaEntity(
                LIST_KEY,
                lastRefreshedAt = 1_000L
            )
        )
        val mediator = mediator(FakeCeylonNewsApi(), now = 1_000L + 60_000L)

        assertEquals(RemoteMediator.InitializeAction.SKIP_INITIAL_REFRESH, mediator.initialize())
    }

    @Test
    fun `refresh writes the page, the next cursor and the freshness row`() = runTest {
        val api = FakeCeylonNewsApi().apply {
            response =
                ListEnvelope(
                    items = listOf(dto("1"), dto("2")),
                    nextCursor = "next",
                    hasMore = true
                )
        }

        val result = mediator(api, now = 5_000L).load(LoadType.REFRESH, pagingState())

        assertTrue(result is MediatorResult.Success)
        assertEquals(2, database.articleDao().count())
        assertEquals("next", database.remoteKeyDao().nextCursor(LIST_KEY))
        assertEquals(5_000L, database.feedMetaDao().get(LIST_KEY)?.lastRefreshedAt)
        assertEquals(listOf<String?>(null), api.requestedCursors)
        assertEquals(listOf<String?>("no-cache"), api.requestedCacheControls)
    }

    @Test
    fun `append without a stored cursor ends pagination`() = runTest {
        val result = mediator(FakeCeylonNewsApi(), now = 1L).load(LoadType.APPEND, pagingState())

        assertTrue(result is MediatorResult.Success)
        assertTrue((result as MediatorResult.Success).endOfPaginationReached)
    }

    @Test
    fun `append follows the cursor stored by refresh`() = runTest {
        val api = FakeCeylonNewsApi().apply {
            response = ListEnvelope(
                items = listOf(dto("1"), dto("2")),
                nextCursor = "next",
                hasMore = true
            )
        }
        val mediator = mediator(api, now = 1L)

        val refreshed = mediator.load(LoadType.REFRESH, pagingState())
        val appended = mediator.load(LoadType.APPEND, pagingState())

        assertFalse((refreshed as MediatorResult.Success).endOfPaginationReached)
        assertFalse((appended as MediatorResult.Success).endOfPaginationReached)
        assertEquals(listOf<String?>(null, "next"), api.requestedCursors)
    }

    @Test
    fun `append after a terminal refresh ends pagination without a request`() = runTest {
        val api = FakeCeylonNewsApi().apply {
            response = ListEnvelope(
                items = listOf(dto("1"), dto("2")),
                nextCursor = null,
                hasMore = false
            )
        }
        val mediator = mediator(api, now = 1L)

        val refreshed = mediator.load(LoadType.REFRESH, pagingState())
        val appended = mediator.load(LoadType.APPEND, pagingState())

        assertTrue((refreshed as MediatorResult.Success).endOfPaginationReached)
        assertTrue((appended as MediatorResult.Success).endOfPaginationReached)
        assertEquals(listOf<String?>(null), api.requestedCursors)
    }

    @Test
    fun `a conditional refresh that answers 304 keeps the stored rows`() = runTest {
        database.articleDao().upsertAll(listOf(stored("1")))
        val api = FakeCeylonNewsApi().apply {
            failure = ApiError.Http(status = 304, code = null, detail = null, requestId = null)
        }

        val result = mediator(api, now = 1L).load(LoadType.REFRESH, pagingState())

        assertTrue(result is MediatorResult.Success)
        assertEquals(1, database.articleDao().count())
    }

    private fun stored(id: String) = ArticleEntity(
        id = id,
        sourceId = "source",
        sourceName = "Source",
        title = "Title $id",
        url = "https://example.test/$id",
        language = "en",
        ingestedAt = 1L,
        excerpt = null,
        imageUrl = null,
        imageWidth = null,
        imageHeight = null,
        fetchedAt = 1L
    )

    private fun mediator(api: FakeCeylonNewsApi, now: Long) = FeedRemoteMediator(
        api = api,
        database = database,
        clock = Clock { now },
        listKey = LIST_KEY,
        language = "en",
        sourceIds = emptyList()
    )

    private fun pagingState() = PagingState<Int, FeedItem>(
        pages = emptyList(),
        anchorPosition = null,
        config = PagingConfig(pageSize = 10),
        leadingPlaceholderCount = 0
    )

    private fun dto(id: String) = ArticleDto(
        id = id,
        source = SourceRefDto(id = "source", name = "Source"),
        title = "Title $id",
        url = "https://example.test/$id",
        language = "en",
        ingestedAt = "2026-09-13T04:35:12Z"
    )

    private companion object {
        const val LIST_KEY = "feed:en:x"
    }
}
