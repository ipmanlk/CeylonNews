package xyz.navinda.ceylonnews.ui.source

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewModelScope
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.MainDispatcherRule
import xyz.navinda.ceylonnews.data.feed.FeedScroll
import xyz.navinda.ceylonnews.data.feed.RefreshPhase
import xyz.navinda.ceylonnews.data.feed.RefreshProgress
import xyz.navinda.ceylonnews.data.feed.RefreshReport
import xyz.navinda.ceylonnews.data.feed.toFeedItem
import xyz.navinda.ceylonnews.data.library.StoredLibraryRepository
import xyz.navinda.ceylonnews.data.model.Language
import xyz.navinda.ceylonnews.data.settings.SettingsRepository
import xyz.navinda.ceylonnews.data.store.NewsDatabase
import xyz.navinda.ceylonnews.data.time.Clock
import xyz.navinda.ceylonnews.ingest.timeline.FeedScreen
import xyz.navinda.ceylonnews.ingest.timeline.FooterState
import xyz.navinda.ceylonnews.ingest.timeline.NetworkState
import xyz.navinda.ceylonnews.testing.StoredTestReader
import xyz.navinda.ceylonnews.testing.TestImageStore
import xyz.navinda.ceylonnews.ui.common.feed.FakeFeedGateway
import xyz.navinda.ceylonnews.ui.common.feed.FakeFeedHandle
import xyz.navinda.ceylonnews.ui.common.feed.FakeFeedNetwork
import xyz.navinda.ceylonnews.ui.common.feed.FakeFeedReadLookup
import xyz.navinda.ceylonnews.ui.common.feed.FakeFeedRefresh
import xyz.navinda.ceylonnews.ui.common.feed.FakeSourceCatalog
import xyz.navinda.ceylonnews.ui.common.feed.FeedSavedKeys
import xyz.navinda.ceylonnews.ui.common.feed.testStoredStory

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
@OptIn(ExperimentalCoroutinesApi::class)
class StoredSourceFeedViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private lateinit var database: NewsDatabase
    private lateinit var settingsFile: File
    private lateinit var settingsScope: CoroutineScope
    private lateinit var settings: SettingsRepository
    private val sourceCatalog = FakeSourceCatalog()
    private lateinit var library: StoredLibraryRepository
    private lateinit var network: FakeFeedNetwork
    private lateinit var gateway: FakeFeedGateway
    private lateinit var refresh: FakeFeedRefresh
    private lateinit var reads: FakeFeedReadLookup
    private lateinit var appScope: CoroutineScope
    private val createdViewModels = mutableListOf<StoredSourceFeedViewModel>()

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            NewsDatabase::class.java
        ).setDriver(BundledSQLiteDriver()).build()
        settingsFile = File.createTempFile("cn-stored-source", ".preferences_pb")
        settingsFile.delete()
        settingsScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        settings = SettingsRepository(
            PreferenceDataStoreFactory.create(
                scope = settingsScope,
                produceFile = { settingsFile }
            )
        )
        runBlocking(Dispatchers.IO) { settings.current() }
        val clock = Clock { NOW }
        library = StoredLibraryRepository(
            database,
            clock,
            StoredTestReader(database, TestImageStore(), clock)
        )
        network = FakeFeedNetwork()
        gateway = FakeFeedGateway(network)
        refresh = FakeFeedRefresh()
        reads = FakeFeedReadLookup()
        appScope = CoroutineScope(SupervisorJob() + mainDispatcherRule.dispatcher)
    }

    @After
    fun tearDown() {
        createdViewModels.forEach { it.viewModelScope.cancel() }
        database.close()
        settingsScope.cancel()
        appScope.cancel()
        settingsFile.delete()
    }

    private fun createSource(
        savedState: SavedStateHandle = SavedStateHandle()
    ): StoredSourceFeedViewModel {
        val viewModel = StoredSourceFeedViewModel(
            gateway = gateway,
            refresh = refresh,
            reads = reads,
            network = network,
            settings = settings,
            sourceCatalog = sourceCatalog,
            savedState = savedState,
            appScope = appScope,
            library = library
        )
        createdViewModels += viewModel
        return viewModel
    }

    @Test
    fun `opening a source resolves its language and refreshes only that source`() = runTest {
        val savedState = SavedStateHandle()
        val viewModel = createSource(savedState)
        runCurrent()
        assertTrue(gateway.opens.isEmpty())
        assertTrue(refresh.requests.isEmpty())

        viewModel.openSource("derana")
        runCurrent()

        val request = gateway.opens.single()
        assertEquals(
            "source:derana:${savedState.get<String>(FeedSavedKeys.SOURCE_SLOT_TOKEN)}",
            request.slot
        )
        assertEquals(FeedScreen.SOURCE, request.screen)
        assertEquals("derana", request.sourceId)
        assertEquals("en", request.language)
        assertEquals(false, request.hideRead)
        assertNull(request.restoreArticleId)

        val refreshRequest = refresh.requests.single()
        assertEquals("en", refreshRequest.language)
        assertEquals(setOf("derana"), refreshRequest.sourceIds)
        assertTrue(refreshRequest.foreground)
        assertFalse(refreshRequest.force)
        assertEquals(NetworkState.READY, refreshRequest.network)

        val handle = gateway.handles.single()
        assertEquals(0, handle.pullRefreshCount)
        assertEquals(1, handle.syncArrivalsCount)
        assertEquals(1, handle.networkChanges.size)
        val state = viewModel.state.value
        assertEquals("derana", state.sourceId)
        assertEquals("Derana", state.sourceName)
        assertFalse(state.refreshing)
        assertFalse(state.archiveLoading)
        assertFalse(state.archiveExhausted)
        assertEquals(FeedScreen.SOURCE, viewModel.feedState.value.screen)
    }

    @Test
    fun `requested stored and publisher languages resolve in that order`() = runTest {
        settings.setLanguage("si")
        runCurrent()
        val viewModel = createSource()
        runCurrent()

        viewModel.openSource("derana", Language.En)
        runCurrent()
        assertEquals("en", gateway.opens.last().language)
        assertEquals("en", refresh.requests.last().language)
        assertEquals(setOf("derana"), refresh.requests.last().sourceIds)

        val firstHandle = gateway.handles.last()
        firstHandle.reconfigurations.clear()
        refresh.requests.clear()
        viewModel.openSource("derana", Language.Ta)
        runCurrent()
        assertEquals("ta", firstHandle.reconfigurations.last().language)
        assertEquals("ta", refresh.requests.last().language)

        refresh.requests.clear()
        viewModel.openSource("ada", Language.Ta)
        runCurrent()
        assertEquals("si", gateway.opens.last().language)
        assertEquals("si", refresh.requests.last().language)
        assertEquals(setOf("ada"), refresh.requests.last().sourceIds)

        refresh.requests.clear()
        viewModel.openSource("aljazeera", Language.Si)
        runCurrent()
        assertEquals("en", gateway.opens.last().language)
        assertEquals("en", refresh.requests.last().language)

        refresh.requests.clear()
        val secondHandle = gateway.handles.last()
        secondHandle.reconfigurations.clear()
        viewModel.openSource("aljazeera", Language.Si)
        runCurrent()
        assertTrue(secondHandle.reconfigurations.isEmpty())
        assertTrue(refresh.requests.isEmpty())
    }

    @Test
    fun `a language change resolves again and hide read only reconfigures`() = runTest {
        val viewModel = createSource()
        runCurrent()
        viewModel.openSource("derana")
        runCurrent()
        val handle = gateway.handles.single()
        handle.reconfigurations.clear()
        refresh.requests.clear()

        settings.setHideRead(true)
        runCurrent()
        assertTrue(handle.reconfigurations.last().hideRead == true)
        assertTrue(refresh.requests.isEmpty())

        handle.reconfigurations.clear()
        settings.setLanguage("si")
        runCurrent()
        assertEquals("si", handle.reconfigurations.last().language)
        assertEquals(true, handle.reconfigurations.last().hideRead)
        assertEquals("si", refresh.requests.last().language)
        assertEquals(setOf("derana"), refresh.requests.last().sourceIds)
    }

    @Test
    fun `source actions archive flags refreshing and menu reach the screen state`() = runTest {
        val viewModel = createSource()
        runCurrent()
        viewModel.openSource("derana", Language.Ta)
        runCurrent()
        val handle = gateway.handles.single()
        handle.actions.clear()
        handle.publishState {
            it.copy(
                footer = FooterState.Loading,
                totalVisible = 3,
                loadedCount = 2
            )
        }
        runCurrent()
        assertTrue(viewModel.archiveLoading.value)
        assertFalse(viewModel.archiveExhausted.value)
        assertTrue(viewModel.state.value.archiveLoading)
        assertFalse(viewModel.state.value.archiveExhausted)

        handle.publishState { it.copy(footer = FooterState.End(emptyList())) }
        handle.actions.clear()
        viewModel.loadOlder()
        viewModel.retryFooter()
        viewModel.keepLooking()
        viewModel.showSaved()
        viewModel.releaseHeld()
        viewModel.syncArrivals()
        viewModel.onPause()
        viewModel.onResume()
        val scroll = FeedScroll(
            firstVisibleId = "story-5",
            lastVisibleId = "story-6",
            atTop = false,
            visibleArticleIds = listOf("story-5", "story-6")
        )
        viewModel.onScroll(scroll)
        runCurrent()

        assertTrue(viewModel.archiveExhausted.value)
        assertFalse(viewModel.archiveLoading.value)
        assertTrue(viewModel.state.value.archiveExhausted)
        assertFalse(viewModel.state.value.archiveLoading)
        assertEquals(
            listOf(
                "loadOlder",
                "retry",
                "keepLooking",
                "showSaved",
                "releaseHeld",
                "syncArrivals",
                "onPause",
                "onResume",
                "onScroll"
            ),
            handle.actions
        )
        assertEquals(listOf(scroll), handle.scrolls)

        val item = testStoredStory("story-5").toFeedItem(false)
        viewModel.openMenu(item)
        assertEquals("story-5", viewModel.menu.article.value?.id)

        handle.positionResult = 8
        assertEquals(8, viewModel.positionOf("story-5"))
        assertEquals(listOf("story-5"), handle.positionCalls)
        handle.positionResult = null
        assertNull(viewModel.positionOf("missing"))

        handle.actions.clear()
        refresh.requests.clear()
        viewModel.refreshArrivals()
        runCurrent()
        assertFalse(refresh.requests.single().foreground)
        assertFalse(refresh.requests.single().force)
        assertEquals("ta", refresh.requests.single().language)
        assertEquals(setOf("derana"), refresh.requests.single().sourceIds)
        assertTrue(handle.actions.contains("syncArrivals"))
    }

    @Test
    fun `refreshing shows progress and a failure keeps stories until consumed`() = runTest {
        val story = testStoredStory("story-1", rowId = 1L, sourceId = "derana")
        gateway.handleFactory = { request ->
            FakeFeedHandle(request, rows = listOf(story), loadedCount = 1)
        }
        runCurrent()
        val viewModel = createSource()
        runCurrent()
        viewModel.openSource("derana")
        runCurrent()
        val handle = gateway.handles.single()
        refresh.requests.clear()
        handle.pullRefreshCount = 0

        val gate = CompletableDeferred<Unit>()
        refresh.hold = gate
        refresh.progress.value = RefreshProgress(
            phase = RefreshPhase.FETCHING,
            done = 2,
            total = 4
        )
        viewModel.refreshSource()
        runCurrent()
        assertTrue(viewModel.feedState.value.refreshing)
        assertTrue(viewModel.state.value.refreshing)
        assertEquals(0.5f, viewModel.progress.value)
        assertTrue(refresh.requests.single().force)

        gate.complete(Unit)
        runCurrent()
        assertFalse(viewModel.feedState.value.refreshing)
        assertFalse(viewModel.feedState.value.refreshFailed)
        assertEquals(1, handle.pullRefreshCount)
        assertEquals(1, viewModel.feedState.value.loadedCount)

        refresh.hold = null
        refresh.progress.value = RefreshProgress()
        refresh.result = Result.success(
            RefreshReport(pipelines = 1, visited = 1, failures = listOf("derana/en"))
        )
        viewModel.refreshSource()
        runCurrent()

        assertEquals(1, handle.pullRefreshCount)
        assertEquals(1, handle.state.value.loadedCount)
        assertEquals(1, viewModel.feedState.value.loadedCount)
        assertTrue(viewModel.feedState.value.refreshFailed)
        assertFalse(viewModel.feedState.value.refreshing)

        viewModel.consumeRefreshFailure()
        runCurrent()
        assertFalse(viewModel.feedState.value.refreshFailed)
    }

    @Test
    fun `switching source closes the old handle and clears its restore story`() = runTest {
        val savedState = SavedStateHandle()
        val viewModel = createSource(savedState)
        runCurrent()
        viewModel.openSource("derana")
        runCurrent()
        val first = gateway.handles.single()
        viewModel.onScroll(
            FeedScroll(
                firstVisibleId = "story-1",
                lastVisibleId = "story-2",
                atTop = false,
                visibleArticleIds = listOf("story-1", "story-2")
            )
        )
        assertEquals("story-1", savedState.get<String>(FeedSavedKeys.SOURCE_LAST_STORY_ID))

        viewModel.openSource("bbc")
        runCurrent()

        assertTrue(first.closed)
        assertNull(savedState.get<String>(FeedSavedKeys.SOURCE_LAST_STORY_ID))
        val secondOpen = gateway.opens.last()
        assertEquals("bbc", secondOpen.sourceId)
        assertEquals("en", secondOpen.language)
        assertNull(secondOpen.restoreArticleId)
        assertEquals(
            "source:bbc:${savedState.get<String>(FeedSavedKeys.SOURCE_SLOT_TOKEN)}",
            secondOpen.slot
        )
        val second = gateway.handles.last()
        viewModel.onScroll(
            FeedScroll(
                firstVisibleId = "story-8",
                lastVisibleId = "story-9",
                atTop = false,
                visibleArticleIds = listOf("story-8", "story-9")
            )
        )
        assertEquals("story-8", savedState.get<String>(FeedSavedKeys.SOURCE_LAST_STORY_ID))

        viewModel.onScroll(FeedScroll(atTop = true))
        assertNull(savedState.get<String>(FeedSavedKeys.SOURCE_LAST_STORY_ID))
        runCurrent()
        assertTrue(second.actions.contains("onScroll"))
    }

    @Test
    fun `rapid source switches open only the last source`() = runTest {
        val viewModel = createSource()
        runCurrent()
        viewModel.openSource("derana")
        viewModel.openSource("bbc")
        runCurrent()

        assertEquals(1, gateway.opens.size)
        assertEquals("bbc", gateway.opens.single().sourceId)
        assertEquals(1, gateway.handles.size)
        viewModel.openSource("ada")
        runCurrent()
        assertTrue(gateway.handles.first().closed)
        assertEquals("ada", gateway.opens.last().sourceId)
        assertEquals("si", gateway.opens.last().language)
    }

    @Test
    fun `process death restores the slot token and the last story`() = runTest {
        val savedState = SavedStateHandle(
            mapOf(
                FeedSavedKeys.SOURCE_SLOT_TOKEN to "kept-token",
                FeedSavedKeys.SOURCE_LAST_STORY_ID to "story-77"
            )
        )
        val viewModel = createSource(savedState)
        runCurrent()

        viewModel.openSource("derana", Language.Ta)
        runCurrent()

        val request = gateway.opens.single()
        assertEquals("source:derana:kept-token", request.slot)
        assertEquals("story-77", request.restoreArticleId)
        assertEquals("ta", request.language)
        assertEquals("story-77", savedState.get<String>(FeedSavedKeys.SOURCE_LAST_STORY_ID))
        assertFalse(viewModel.feedState.value.closed)
    }

    @Test
    fun `clearing the view model store closes the feed handle`() = runTest {
        val store = ViewModelStore()
        val provider = ViewModelProvider(
            store,
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    createSource() as T
            }
        )
        val viewModel = provider[StoredSourceFeedViewModel::class.java]
        runCurrent()
        viewModel.openSource("derana")
        runCurrent()
        val handle = gateway.handles.single()

        store.clear()
        runCurrent()

        assertTrue(handle.closed)
        viewModel.loadOlder()
        runCurrent()
        assertFalse(handle.actions.contains("loadOlder"))
    }

    @Test
    fun `offline blocks refresh and recovers when the network returns`() = runTest {
        assertSourceNetworkBlocked(NetworkState.OFFLINE)
    }

    @Test
    fun `mobile data off blocks refresh and recovers when the network returns`() = runTest {
        assertSourceNetworkBlocked(NetworkState.MOBILE_DATA_OFF)
    }

    @Test
    fun `Data Saver blocks refresh and recovers when the network returns`() = runTest {
        assertSourceNetworkBlocked(NetworkState.DATA_SAVER)
    }

    private suspend fun kotlinx.coroutines.test.TestScope.assertSourceNetworkBlocked(
        blocked: NetworkState
    ) {
        network.set(blocked)
        val viewModel = createSource()
        runCurrent()
        viewModel.openSource("derana")
        runCurrent()

        val handle = gateway.handles.single()
        val state = viewModel.feedState.value
        assertEquals(blocked, state.network)
        assertTrue(state.blocked)
        assertEquals(FooterState.Blocked(blocked), state.footer)
        assertTrue(state.canShowSaved)
        assertTrue(refresh.requests.isEmpty())
        assertEquals(0, handle.pullRefreshCount)

        viewModel.refreshSource()
        viewModel.refreshArrivals()
        runCurrent()
        assertTrue(refresh.requests.isEmpty())
        assertFalse(viewModel.feedState.value.refreshFailed)
        assertFalse(viewModel.feedState.value.refreshing)
        assertEquals(0, handle.pullRefreshCount)

        network.set(NetworkState.READY)
        runCurrent()
        val ready = viewModel.feedState.value
        assertEquals(NetworkState.READY, ready.network)
        assertFalse(ready.blocked)
        assertEquals(FooterState.None, ready.footer)

        assertEquals(1, refresh.requests.size)

        viewModel.refreshSource()
        runCurrent()
        assertEquals(2, refresh.requests.size)
        assertTrue(refresh.requests.all { it.sourceIds == setOf("derana") })
        assertEquals(1, handle.pullRefreshCount)
    }

    private companion object {
        const val NOW = 1_800_000_000_000L
    }
}
