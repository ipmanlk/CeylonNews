package xyz.navinda.ceylonnews.ui.search

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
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
        viewModel = SearchViewModel(
            searchRepository = SearchRepository(database),
            sourceRepository = SourceRepository(clock),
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
        runCurrent()

        viewModel.setQuery("cr")
        runCurrent()
        advanceTimeBy(1_000)

        assertTrue(viewModel.state.value.hint)
        assertFalse(viewModel.state.value.active)
    }

    @Test
    fun `a query becomes active once the debounce passes`() = runTest {
        backgroundScope.launch { viewModel.state.collect { } }
        runCurrent()

        viewModel.setQuery("cricket")
        runCurrent()
        advanceTimeBy(DEBOUNCE_MILLIS - 1)
        runCurrent()
        assertEquals("", viewModel.state.value.submitted)

        advanceTimeBy(2)
        runCurrent()
        assertEquals("cricket", viewModel.state.value.submitted)
    }

    @Test
    fun `the search action accepts the query without waiting for the debounce`() = runTest {
        backgroundScope.launch { viewModel.state.collect { } }
        runCurrent()

        viewModel.setQuery("cricket")
        runCurrent()
        viewModel.submitQuery()
        runCurrent()

        assertEquals("cricket", viewModel.state.value.submitted)
        assertFalse(viewModel.state.value.searching)
    }

    @Test
    fun `a superseded query never becomes the accepted one`() = runTest {
        val accepted = mutableListOf<String>()
        backgroundScope.launch { viewModel.state.collect { accepted += it.submitted } }
        runCurrent()

        viewModel.setQuery("cric")
        runCurrent()
        advanceTimeBy(100)
        runCurrent()
        assertTrue("the debounce has not elapsed yet", accepted.all { it.isEmpty() })

        viewModel.setQuery("cricket")
        advanceTimeBy(DEBOUNCE_MILLIS + 1)
        runCurrent()

        assertEquals("cricket", viewModel.state.value.submitted)
        assertFalse("the superseded query was accepted", accepted.contains("cric"))
    }

    @Test
    fun `all languages is a real filter rather than the preferred language`() = runTest {
        backgroundScope.launch { viewModel.filterState.collect { } }
        runCurrent()
        viewModel.setLanguageFilter(null)
        runCurrent()
        assertTrue(viewModel.filterState.value.allLanguages)

        viewModel.setLanguageFilter(Language.Si)
        runCurrent()
        assertFalse(viewModel.filterState.value.allLanguages)
        assertEquals(Language.Si, viewModel.filterState.value.languageFilter)
    }

    private companion object {
        const val DEBOUNCE_MILLIS = 300L
    }
}
