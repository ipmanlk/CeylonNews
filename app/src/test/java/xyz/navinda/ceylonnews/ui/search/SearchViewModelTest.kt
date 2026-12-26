package xyz.navinda.ceylonnews.ui.search

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.lifecycle.viewModelScope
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
import xyz.navinda.ceylonnews.data.db.CnDatabase
import xyz.navinda.ceylonnews.data.model.Language
import xyz.navinda.ceylonnews.data.repository.LibraryRepository
import xyz.navinda.ceylonnews.data.repository.SearchRepository
import xyz.navinda.ceylonnews.data.repository.SourceRepository
import xyz.navinda.ceylonnews.data.settings.SettingsRepository
import xyz.navinda.ceylonnews.data.time.Clock

/** Search debounces accepted text before creating a local search pager. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private lateinit var database: CnDatabase
    private lateinit var settingsFile: File
    private lateinit var dataStore: DataStore<Preferences>
    private lateinit var settings: SettingsRepository
    private lateinit var viewModel: SearchViewModel

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            CnDatabase::class.java
        ).setDriver(BundledSQLiteDriver()).build()
        settingsFile = File.createTempFile("cn-search-settings", ".preferences_pb")
        settingsFile.delete()
        dataStore = PreferenceDataStoreFactory.create(produceFile = { settingsFile })
        val clock = Clock { 1_000L }
        settings = SettingsRepository(dataStore)
        viewModel = SearchViewModel(
            searchRepository = SearchRepository(database),
            sourceRepository = SourceRepository(clock),
            settings = settings,
            libraryRepository = LibraryRepository(database, clock)
        )
    }

    @After
    fun tearDown() {
        // Stop the view model's own coroutines before the dispatcher is reset.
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
        // Write on a real IO thread so the file edit cannot stall the virtual
        // clock while the state waits for its read.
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

    /**
     * The state flows are fed by the settings file and the database, so their
     * first value arrives after a real read that no amount of virtual time
     * reaches. Waiting here keeps later assertions from reading the initial
     * value instead of the one under test.
     */
    private suspend fun TestScope.awaitFirst(flow: Flow<*>) {
        val ready = CompletableDeferred<Unit>()
        backgroundScope.launch { flow.collect { ready.complete(Unit) } }
        ready.await()
    }

    /** Waits for the state flow to emit a state that [matching] accepts. */
    private suspend fun settledState(matching: (SearchUiState) -> Boolean): SearchUiState =
        viewModel.state.first(matching)

    private companion object {
        const val DEBOUNCE_MILLIS = 300L
    }
}
