package xyz.navinda.ceylonnews.data.paging

import androidx.paging.ExperimentalPagingApi
import androidx.paging.LoadType
import androidx.paging.PagingConfig
import androidx.paging.PagingSource
import androidx.paging.PagingState
import androidx.paging.RemoteMediator.MediatorResult
import androidx.room3.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.db.CnDatabase
import xyz.navinda.ceylonnews.data.db.SearchResultItem
import xyz.navinda.ceylonnews.data.network.dto.ArticleDto
import xyz.navinda.ceylonnews.data.network.dto.ListEnvelope
import xyz.navinda.ceylonnews.data.network.dto.SourceRefDto
import xyz.navinda.ceylonnews.data.time.Clock

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
@OptIn(ExperimentalPagingApi::class)
class SearchRemoteMediatorTest {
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
    fun `refresh writes the ranked order`() = runTest {
        val api = FakeCeylonNewsApi().apply {
            searchResponse =
                ListEnvelope(items = listOf(dto("a"), dto("b"), dto("c")), hasMore = false)
        }

        val result = mediator(api).load(LoadType.REFRESH, pagingState())

        assertTrue(result is MediatorResult.Success)
        assertEquals(listOf("a", "b", "c"), database.searchDao().articleIds(LIST_KEY))
        assertEquals(listOf("cricket"), api.requestedQueries)
    }

    @Test
    fun `refresh stores each row's snippet`() = runTest {
        val api = FakeCeylonNewsApi().apply {
            searchResponse = ListEnvelope(
                items = listOf(dto("a", snippet = "first match"), dto("b")),
                hasMore = false
            )
        }

        mediator(api).load(LoadType.REFRESH, pagingState())

        val snippets = database.searchDao().paging(LIST_KEY).load(
            PagingSource.LoadParams.Refresh(key = null, loadSize = 10, placeholdersEnabled = false)
        ).let { it as PagingSource.LoadResult.Page }.data.associate { it.article.id to it.snippet }

        assertEquals(mapOf("a" to "first match", "b" to null), snippets)
    }

    @Test
    fun `an empty result set writes nothing`() = runTest {
        val api = FakeCeylonNewsApi().apply { searchResponse = ListEnvelope() }

        mediator(api).load(LoadType.REFRESH, pagingState())

        assertEquals(emptyList<String>(), database.searchDao().articleIds(LIST_KEY))
        assertEquals(0, database.articleDao().count())
    }

    @Test
    fun `append without a stored cursor ends pagination`() = runTest {
        val result = mediator(FakeCeylonNewsApi()).load(LoadType.APPEND, pagingState())

        assertTrue(result is MediatorResult.Success)
        assertTrue((result as MediatorResult.Success).endOfPaginationReached)
    }

    private fun mediator(
        api: FakeCeylonNewsApi,
        sourceIds: List<String> = emptyList(),
        language: String = "en"
    ) = SearchRemoteMediator(
        api = api,
        database = database,
        clock = Clock { 1_000L },
        listKey = LIST_KEY,
        query = "cricket",
        language = language,
        sourceIds = sourceIds
    )

    private fun pagingState() = PagingState<Int, SearchResultItem>(
        pages = emptyList(),
        anchorPosition = null,
        config = PagingConfig(pageSize = 20),
        leadingPlaceholderCount = 0
    )

    private fun dto(id: String, snippet: String? = null) = ArticleDto(
        id = id,
        source = SourceRefDto(id = "source", name = "Source"),
        title = "Title $id",
        url = "https://example.test/$id",
        language = "en",
        ingestedAt = "2026-09-13T04:35:12Z",
        snippet = snippet
    )

    private companion object {
        const val LIST_KEY = "search:en:x"
    }
}
