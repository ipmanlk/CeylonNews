package xyz.navinda.ceylonnews.ui.search

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.lifecycle.viewModelScope
import androidx.paging.testing.asSnapshot
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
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
import xyz.navinda.ceylonnews.data.library.LibrarySource
import xyz.navinda.ceylonnews.data.library.SourceCatalog
import xyz.navinda.ceylonnews.data.library.StoredLibraryRepository
import xyz.navinda.ceylonnews.data.library.StoredSearchRepository
import xyz.navinda.ceylonnews.data.model.Language
import xyz.navinda.ceylonnews.data.settings.SettingsRepository
import xyz.navinda.ceylonnews.data.store.NewsDatabase
import xyz.navinda.ceylonnews.data.time.Clock
import xyz.navinda.ceylonnews.testing.StoredTestReader
import xyz.navinda.ceylonnews.testing.TestImageStore
import xyz.navinda.ceylonnews.testing.storeTestStory

/** The stored search screen debounces accepted text and keeps its filters. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
@OptIn(ExperimentalCoroutinesApi::class)
class StoredSearchViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private lateinit var database: NewsDatabase
    private lateinit var settingsFile: File
    private lateinit var dataStore: DataStore<Preferences>
    private lateinit var settings: SettingsRepository
    private lateinit var viewModel: StoredSearchViewModel

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            NewsDatabase::class.java
        ).setDriver(BundledSQLiteDriver()).build()
        settingsFile = File.createTempFile("cn-stored-search-settings", ".preferences_pb")
        settingsFile.delete()
        dataStore = PreferenceDataStoreFactory.create(produceFile = { settingsFile })
        val clock = Clock { 1_000L }
        settings = SettingsRepository(dataStore)
        val reader = StoredTestReader(database, TestImageStore(), clock)
        viewModel = StoredSearchViewModel(
            searchRepository = StoredSearchRepository(database),
            sourceCatalog = FakeSourceCatalog(),
            settings = settings,
            libraryRepository = StoredLibraryRepository(database, clock, reader)
        )
    }

    @After
    fun tearDown() {
        viewModel.viewModelScope.cancel()
        database.close()
        settingsFile.delete()
    }

    @Test
    fun `one or two characters stay a hint`() = runTest {
        awaitFirst(viewModel.state)

        viewModel.setQuery("cr")
        advanceTimeBy(1_000)

        val state = settledState { it.query == "cr" }
        assertTrue(state.hint)
        assertFalse(state.active)
    }

    @Test
    fun `a query becomes active once the debounce passes`() = runTest {
        awaitFirst(viewModel.state)

        viewModel.setQuery("cricket")
        runCurrent()
        advanceTimeBy(DEBOUNCE_MILLIS - 1)
        runCurrent()
        assertEquals("", viewModel.state.value.submitted)

        advanceTimeBy(2)
        runCurrent()
        assertEquals("cricket", settledState { it.submitted.isNotEmpty() }.submitted)
    }

    @Test
    fun `the search action accepts the query without waiting for the debounce`() = runTest {
        awaitFirst(viewModel.state)
        runBlocking(Dispatchers.IO) { settings.addRecentSearch("ready") }
        settledState { it.recent.isNotEmpty() }

        viewModel.setQuery("cricket")
        runCurrent()
        assertEquals("", viewModel.state.value.submitted)
        val atSubmit = testScheduler.currentTime

        viewModel.submitQuery()
        runCurrent()

        val state = viewModel.state.value
        assertEquals("cricket", state.submitted)
        assertFalse(state.searching)
        assertEquals(
            "the action accepted the query without advancing the clock",
            atSubmit,
            testScheduler.currentTime
        )
    }

    @Test
    fun `a superseded query never becomes the accepted one`() = runTest {
        val accepted = mutableListOf<String>()
        val firstEmission = CompletableDeferred<Unit>()
        backgroundScope.launch {
            viewModel.state.collect {
                accepted += it.submitted
                firstEmission.complete(Unit)
            }
        }
        firstEmission.await()

        viewModel.setQuery("cric")
        runCurrent()
        advanceTimeBy(100)
        runCurrent()
        assertTrue("the debounce has not elapsed yet", accepted.all { it.isEmpty() })

        viewModel.setQuery("cricket")
        advanceTimeBy(DEBOUNCE_MILLIS + 1)
        runCurrent()

        assertEquals("cricket", settledState { it.submitted.isNotEmpty() }.submitted)
        assertFalse("the superseded query was accepted", accepted.contains("cric"))
    }

    @Test
    fun `all languages is a real filter rather than the preferred language`() = runTest {
        awaitFirst(viewModel.filterState)
        viewModel.setLanguageFilter(null)
        val all = viewModel.filterState.first { it.allLanguages }
        assertTrue(all.allLanguages)

        viewModel.setLanguageFilter(Language.Si)
        val sinhala = viewModel.filterState.first { it.languageFilter == Language.Si }
        assertFalse(sinhala.allLanguages)
        assertEquals(Language.Si, sinhala.languageFilter)
    }

    @Test
    fun `a source selection narrows results and clearing it searches all`() = runTest {
        storeTestStory(database, "one", title = "Cricket final", sourceId = "daily")
        storeTestStory(database, "two", title = "Cricket scores", sourceId = "bbc")

        awaitFirst(viewModel.filterState)
        settledState { true }
        viewModel.recordResults()
        viewModel.useRecent("ignored")

        viewModel.setQuery("cricket")
        viewModel.submitQuery()
        runCurrent()
        val all = viewModel.results.asSnapshot()
        assertEquals(setOf("one", "two"), all.map { it.article.id }.toSet())

        viewModel.toggleSourceFilter("daily")
        runCurrent()
        val narrowed = viewModel.results.asSnapshot()
        assertEquals(listOf("one"), narrowed.map { it.article.id })

        viewModel.clearSourceFilters()
        runCurrent()
        assertEquals(2, viewModel.results.asSnapshot().size)
    }

    @Test
    fun `recent searches keep at most five and are cleared`() = runTest {
        awaitFirst(viewModel.state)
        runBlocking(Dispatchers.IO) {
            repeat(6) { index -> settings.addRecentSearch("query $index") }
        }
        val state = settledState { it.recent.size == 5 }
        assertEquals(listOf("query 5", "query 4", "query 3", "query 2", "query 1"), state.recent)

        viewModel.removeRecent("query 5")
        assertEquals(
            listOf("query 4", "query 3", "query 2", "query 1"),
            settledState { it.recent.size == 4 }.recent
        )
        viewModel.clearRecent()
        assertEquals(emptyList<String>(), settledState { it.recent.isEmpty() }.recent)
    }

    private suspend fun TestScope.awaitFirst(flow: Flow<*>) {
        val ready = CompletableDeferred<Unit>()
        backgroundScope.launch { flow.collect { ready.complete(Unit) } }
        ready.await()
    }

    private suspend fun settledState(matching: (SearchUiState) -> Boolean): SearchUiState =
        viewModel.state.first(matching)

    private companion object {
        const val DEBOUNCE_MILLIS = 300L
    }
}

private class FakeSourceCatalog : SourceCatalog {
    override fun observeSources(): Flow<List<LibrarySource>> = flowOf(
        listOf(
            LibrarySource("source", "Source", setOf("en", "si", "ta")),
            LibrarySource("daily", "Daily", setOf("en")),
            LibrarySource("bbc", "BBC", setOf("en"))
        )
    )

    override suspend fun refresh() = Unit
}
