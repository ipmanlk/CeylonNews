package xyz.navinda.ceylonnews.ui.search

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.room3.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.MainDispatcherRule
import xyz.navinda.ceylonnews.data.db.CnDatabase
import xyz.navinda.ceylonnews.data.network.CeylonNewsApi
import xyz.navinda.ceylonnews.data.network.dto.ArticleDetailDto
import xyz.navinda.ceylonnews.data.network.dto.ArticleDto
import xyz.navinda.ceylonnews.data.network.dto.HealthDto
import xyz.navinda.ceylonnews.data.network.dto.ListEnvelope
import xyz.navinda.ceylonnews.data.network.dto.SourceDto
import xyz.navinda.ceylonnews.data.network.dto.SourceRefDto
import xyz.navinda.ceylonnews.data.network.dto.SourcesEnvelope
import xyz.navinda.ceylonnews.data.repository.LibraryRepository
import xyz.navinda.ceylonnews.data.repository.SearchRepository
import xyz.navinda.ceylonnews.data.repository.SourceRepository
import xyz.navinda.ceylonnews.data.settings.SettingsRepository
import xyz.navinda.ceylonnews.data.time.Clock

/**
 * Search debounces, ignores short queries and turns each accepted query into its
 * own pager. A superseded query never reaches the server.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private lateinit var database: CnDatabase
    private lateinit var settingsFile: File
    private lateinit var dataStore: DataStore<Preferences>
    private lateinit var api: RecordingSearchApi
    private lateinit var viewModel: SearchViewModel

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            CnDatabase::class.java
        ).setDriver(AndroidSQLiteDriver()).build()
        settingsFile = File.createTempFile("cn-search-settings", ".preferences_pb")
        settingsFile.delete()
        dataStore = PreferenceDataStoreFactory.create(produceFile = { settingsFile })
        api = RecordingSearchApi()
        val clock = Clock { 1_000L }
        viewModel = SearchViewModel(
            searchRepository = SearchRepository(api, database, clock),
            sourceRepository = SourceRepository(api, database, clock),
            settings = SettingsRepository(dataStore),
            libraryRepository = LibraryRepository(database, clock)
        )
    }

    @After
    fun tearDown() {
        database.close()
        settingsFile.delete()
    }

    @Test
    fun `one or two characters stay a hint`() = runTest {
        backgroundScope.launch { viewModel.state.collect { } }

        viewModel.setQuery("cr")
        advanceTimeBy(1_000)
        runCurrent()

        assertEquals(emptyList<String>(), api.queries)
        val state = viewModel.state.value
        assertTrue(state.hint)
        assertFalse(state.active)
    }

    @Test
    fun `a query reaches the server once the debounce passes`() = runTest {
        backgroundScope.launch { viewModel.state.collect { } }

        viewModel.setQuery("cricket")
        advanceTimeBy(DEBOUNCE_MILLIS - 1)
        runCurrent()
        assertEquals("", viewModel.state.value.submitted)

        advanceTimeBy(2)
        runCurrent()
        assertEquals("cricket", viewModel.state.value.submitted)
    }

    @Test
    fun `a superseded query never becomes the accepted one`() = runTest {
        val accepted = mutableListOf<String>()
        backgroundScope.launch { viewModel.state.collect { accepted += it.submitted } }

        viewModel.setQuery("cric")
        advanceTimeBy(100)
        runCurrent()
        assertTrue("the debounce has not elapsed yet", accepted.all { it.isEmpty() })

        viewModel.setQuery("cricket")
        advanceTimeBy(DEBOUNCE_MILLIS + 1)
        runCurrent()

        assertFalse("the superseded query was accepted", accepted.contains("cric"))
        assertEquals("cricket", viewModel.state.value.submitted)
    }

    private class RecordingSearchApi : CeylonNewsApi {
        val queries = mutableListOf<String>()

        override suspend fun feed(
            cursor: String?,
            pageSize: Int,
            language: String?,
            sourceIds: String?,
            since: String?,
            includeExcerpt: Boolean,
            cacheControl: String?
        ): ListEnvelope<ArticleDto> = ListEnvelope()

        override suspend fun article(
            id: String,
            includeContentText: Boolean,
            cacheControl: String?
        ): ArticleDetailDto = error("not used")

        override suspend fun related(
            id: String,
            limit: Int,
            language: String?,
            cacheControl: String?
        ): ListEnvelope<ArticleDto> = ListEnvelope()

        override suspend fun recent(
            sourceId: String?,
            language: String?,
            pageSize: Int,
            cacheControl: String?
        ): ListEnvelope<ArticleDto> = ListEnvelope()

        override suspend fun search(
            query: String,
            cursor: String?,
            pageSize: Int,
            language: String?,
            sourceIds: String?,
            cacheControl: String?
        ): ListEnvelope<ArticleDto> {
            queries += query
            return ListEnvelope(
                items = listOf(
                    ArticleDto(
                        id = "article-1",
                        source = SourceRefDto(id = "source", name = "Source"),
                        title = "Title",
                        url = "https://example.test/1",
                        language = "en",
                        ingestedAt = "2026-09-13T04:35:12Z"
                    )
                ),
                hasMore = false
            )
        }

        override suspend fun sources(
            language: String?,
            cacheControl: String?
        ): SourcesEnvelope = SourcesEnvelope(items = listOf(SourceDto(id = "s", name = "S")))

        override suspend fun health(): HealthDto = HealthDto(status = "ok", version = "2.0.0")
    }

    private companion object {
        const val DEBOUNCE_MILLIS = 300L
    }
}
