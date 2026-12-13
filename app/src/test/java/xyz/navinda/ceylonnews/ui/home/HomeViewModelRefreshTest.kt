package xyz.navinda.ceylonnews.ui.home

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.MainDispatcherRule
import xyz.navinda.ceylonnews.data.db.CnDatabase
import xyz.navinda.ceylonnews.data.repository.ArchiveReason
import xyz.navinda.ceylonnews.data.repository.ArchiveReport
import xyz.navinda.ceylonnews.data.repository.ArticleContentRefresher
import xyz.navinda.ceylonnews.data.repository.BodyPrefetchCoordinator
import xyz.navinda.ceylonnews.data.repository.BrowserDiscovery
import xyz.navinda.ceylonnews.data.repository.FeedRefreshOperations
import xyz.navinda.ceylonnews.data.repository.FeedRepository
import xyz.navinda.ceylonnews.data.repository.LibraryRepository
import xyz.navinda.ceylonnews.data.repository.RefreshReport
import xyz.navinda.ceylonnews.data.repository.SourceRepository
import xyz.navinda.ceylonnews.data.settings.SettingsRepository
import xyz.navinda.ceylonnews.data.time.Clock
import xyz.navinda.ceylonnews.platform.NetworkStatus

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModelRefreshTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private lateinit var database: CnDatabase
    private lateinit var settingsFile: File
    private lateinit var settings: SettingsRepository
    private lateinit var sourceRepository: SourceRepository
    private lateinit var refreshOperations: RecordingRefreshOperations
    private lateinit var viewModel: HomeViewModel

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            CnDatabase::class.java
        ).setDriver(BundledSQLiteDriver()).build()
        settingsFile = File.createTempFile("cn-home-refresh", ".preferences_pb")
        settingsFile.delete()
        settings = SettingsRepository(
            PreferenceDataStoreFactory.create(produceFile = { settingsFile })
        )
        val clock = Clock { NOW }
        sourceRepository = SourceRepository(clock)
        refreshOperations = RecordingRefreshOperations()
        viewModel = HomeViewModel(
            feedRepository = FeedRepository(database),
            sourceRepository = sourceRepository,
            settings = settings,
            libraryRepository = LibraryRepository(database, clock),
            refreshCoordinator = refreshOperations,
            bodyPrefetch = BodyPrefetchCoordinator(
                database,
                ArticleContentRefresher { Result.success(Unit) }
            ),
            networkMonitor = TestNetworkStatus
        )
    }

    @After
    fun tearDown() {
        database.close()
        settingsFile.delete()
    }

    @Test
    fun `selecting a source immediately requests discovery for that source`() = runTest {
        backgroundScope.launch { viewModel.state.collect() }
        sourceRepository.refresh()
        runCurrent()
        refreshOperations.requests.clear()

        viewModel.toggleSource("derana")
        runCurrent()

        assertTrue(
            refreshOperations.requests.any { request ->
                request.language == "en" &&
                    request.sourceIds == setOf("derana") &&
                    request.force
            }
        )
    }

    @Test
    fun `changing language immediately refreshes its selected feed`() = runTest {
        backgroundScope.launch { viewModel.state.collect() }
        sourceRepository.refresh()
        runCurrent()
        settings.setSelectedSourceIds("en", listOf("bbc"))
        settings.setSelectedSourceIds("si", listOf("ada", "derana"))
        runCurrent()
        refreshOperations.requests.clear()

        settings.setLanguage("si")
        runCurrent()

        assertTrue(
            refreshOperations.requests.any { request ->
                request.language == "si" &&
                    request.sourceIds == setOf("ada", "derana") &&
                    request.force
            }
        )
    }

    @Test
    fun `changing source selection in settings immediately refreshes that feed`() = runTest {
        backgroundScope.launch { viewModel.state.collect() }
        sourceRepository.refresh()
        runCurrent()
        refreshOperations.requests.clear()

        settings.setSelectedSourceIds("en", listOf("bbc"))
        runCurrent()

        assertTrue(
            refreshOperations.requests.any { request ->
                request.language == "en" &&
                    request.sourceIds == setOf("bbc") &&
                    request.force
            }
        )
    }

    @Test
    fun `All restores configured sources without enabling the rest`() = runTest {
        backgroundScope.launch { viewModel.state.collect() }
        sourceRepository.refresh()
        settings.setSelectedSourceIds("en", listOf("bbc", "derana"))
        runCurrent()
        refreshOperations.requests.clear()

        viewModel.toggleSource("bbc")
        runCurrent()
        refreshOperations.requests.clear()
        viewModel.clearSources()
        runCurrent()

        assertEquals(listOf("bbc", "derana"), settings.current().sourcesFor("en"))
        assertEquals(setOf("bbc", "derana"), viewModel.state.value.sources.map { it.id }.toSet())
        assertEquals(emptySet<String>(), viewModel.state.value.selectedIds)
        assertTrue(
            refreshOperations.requests.any { request ->
                request.sourceIds == setOf("bbc", "derana") && request.force
            }
        )
    }

    @Test
    fun `rapid source changes coalesce to the latest selection`() = runTest {
        backgroundScope.launch { viewModel.state.collect() }
        sourceRepository.refresh()
        runCurrent()
        refreshOperations.requests.clear()
        val finishFirstRefresh = CompletableDeferred<Unit>()
        refreshOperations.holdNextRefresh = finishFirstRefresh

        viewModel.toggleSource("derana")
        runCurrent()
        viewModel.toggleSource("bbc")
        runCurrent()
        finishFirstRefresh.complete(Unit)
        runCurrent()

        assertTrue(
            refreshOperations.requests.any { request ->
                request.sourceIds == setOf("derana", "bbc") && request.force
            }
        )
    }

    @Test
    fun `deselecting the last source returns to All and refreshes every source`() = runTest {
        backgroundScope.launch { viewModel.state.collect() }
        sourceRepository.refresh()
        runCurrent()
        viewModel.toggleSource("derana")
        runCurrent()
        refreshOperations.requests.clear()

        viewModel.toggleSource("derana")
        runCurrent()

        assertTrue(refreshOperations.requests.any { request -> request.sourceIds == null })
    }

    private data class RefreshRequest(
        val language: String?,
        val sourceIds: Set<String>?,
        val force: Boolean,
        val browserDiscovery: BrowserDiscovery
    )

    private class RecordingRefreshOperations : FeedRefreshOperations {
        val requests = mutableListOf<RefreshRequest>()
        var holdNextRefresh: CompletableDeferred<Unit>? = null

        override suspend fun refresh(
            language: String?,
            sourceIds: Set<String>?,
            foreground: Boolean,
            force: Boolean,
            includeBodies: Boolean,
            browserDiscovery: BrowserDiscovery,
            onSourceFinished: ((done: Int, total: Int) -> Unit)?
        ): Result<RefreshReport> {
            requests += RefreshRequest(language, sourceIds, force, browserDiscovery)
            holdNextRefresh?.let { gate ->
                holdNextRefresh = null
                gate.await()
            }
            return Result.success(
                RefreshReport(
                    sourcesVisited = 1,
                    sourcesSkipped = 0,
                    discovered = 0,
                    summariesStored = 0,
                    bodiesStored = 0,
                    rejected = 0,
                    failures = emptyList()
                )
            )
        }

        override suspend fun archive(
            language: String?,
            sourceIds: Set<String>?,
            reason: ArchiveReason,
            foreground: Boolean,
            maxPages: Int,
            maxSources: Int
        ): Result<ArchiveReport> = Result.success(
            ArchiveReport(
                sourcesVisited = 0,
                sourcesSkipped = 0,
                inserted = 0,
                gapsRepaired = 0,
                gapsPending = 0,
                exhausted = true
            )
        )
    }

    private object TestNetworkStatus : NetworkStatus {
        override val isOnline = flowOf(true)

        override fun isMetered(): Boolean = false
    }

    private companion object {
        const val NOW = 1_800_000_000_000L
    }
}
