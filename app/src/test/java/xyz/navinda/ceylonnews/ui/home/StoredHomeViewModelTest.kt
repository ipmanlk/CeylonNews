package xyz.navinda.ceylonnews.ui.home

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
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.util.Base64
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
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
import xyz.navinda.ceylonnews.data.catalog.CatalogInstall
import xyz.navinda.ceylonnews.data.catalog.CatalogStore
import xyz.navinda.ceylonnews.data.catalog.CatalogUpdater
import xyz.navinda.ceylonnews.data.catalog.PackagedBundle
import xyz.navinda.ceylonnews.data.catalog.SignedBundle
import xyz.navinda.ceylonnews.data.feed.FeedRequest
import xyz.navinda.ceylonnews.data.feed.FeedScroll
import xyz.navinda.ceylonnews.data.feed.RefreshReport
import xyz.navinda.ceylonnews.data.feed.toArticleEntity
import xyz.navinda.ceylonnews.data.feed.toFeedItem
import xyz.navinda.ceylonnews.data.health.SourceHealthRepository
import xyz.navinda.ceylonnews.data.library.StoredLibraryRepository
import xyz.navinda.ceylonnews.data.model.FeedDensity
import xyz.navinda.ceylonnews.data.model.Language
import xyz.navinda.ceylonnews.data.model.ResumeEntry
import xyz.navinda.ceylonnews.data.settings.SettingsRepository
import xyz.navinda.ceylonnews.data.settings.SourceChoice
import xyz.navinda.ceylonnews.data.settings.SourceSettingsCatalog
import xyz.navinda.ceylonnews.data.store.NewsDatabase
import xyz.navinda.ceylonnews.data.time.Clock
import xyz.navinda.ceylonnews.ingest.recipe.BundleReader
import xyz.navinda.ceylonnews.ingest.timeline.FeedScreen
import xyz.navinda.ceylonnews.ingest.timeline.FooterState
import xyz.navinda.ceylonnews.ingest.timeline.NetworkState
import xyz.navinda.ceylonnews.platform.work.CatalogPackagedBundle
import xyz.navinda.ceylonnews.testing.StoredTestReader
import xyz.navinda.ceylonnews.testing.TestImageStore
import xyz.navinda.ceylonnews.ui.common.feed.FakeFeedGateway
import xyz.navinda.ceylonnews.ui.common.feed.FakeFeedHandle
import xyz.navinda.ceylonnews.ui.common.feed.FakeFeedNetwork
import xyz.navinda.ceylonnews.ui.common.feed.FakeFeedReadLookup
import xyz.navinda.ceylonnews.ui.common.feed.FakeFeedRefresh
import xyz.navinda.ceylonnews.ui.common.feed.FakeSourceCatalog
import xyz.navinda.ceylonnews.ui.common.feed.FeedSavedKeys
import xyz.navinda.ceylonnews.ui.common.feed.ResumeSource
import xyz.navinda.ceylonnews.ui.common.feed.testStoredStory

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
@OptIn(ExperimentalCoroutinesApi::class)
class StoredHomeViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private lateinit var database: NewsDatabase
    private lateinit var settingsFile: File
    private lateinit var settingsScope: CoroutineScope
    private lateinit var settings: SettingsRepository
    private val sourceCatalog = FakeSourceCatalog()
    private lateinit var settingsCatalog: SourceSettingsCatalog
    private lateinit var settingsCatalogStore: CatalogStore
    private lateinit var catalogReader: BundleReader
    private lateinit var catalogKey: KeyPair
    private lateinit var library: StoredLibraryRepository
    private lateinit var network: FakeFeedNetwork
    private lateinit var gateway: FakeFeedGateway
    private lateinit var refresh: FakeFeedRefresh
    private lateinit var reads: FakeFeedReadLookup
    private lateinit var appScope: CoroutineScope
    private val createdViewModels = mutableListOf<StoredHomeViewModel>()

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            NewsDatabase::class.java
        ).setDriver(BundledSQLiteDriver()).build()
        settingsFile = File.createTempFile("cn-stored-home", ".preferences_pb")
        settingsFile.delete()
        settingsScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        settings = SettingsRepository(
            PreferenceDataStoreFactory.create(
                scope = settingsScope,
                produceFile = { settingsFile }
            )
        )
        runBlocking(Dispatchers.IO) { settings.current() }
        catalogKey = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
        catalogReader = BundleReader(
            mapOf(
                TEST_CATALOG_KEY to
                    Base64.getEncoder().encodeToString(catalogKey.public.encoded)
            )
        )
        settingsCatalogStore = CatalogStore(
            database,
            File(settingsFile.parent, "source-settings-catalog-test"),
            PackagedBundle { signedBundle(setOf("derana"), 1) },
            reader = catalogReader
        )
        runBlocking(Dispatchers.IO) { settingsCatalogStore.load() }
        settingsCatalog = SourceSettingsCatalog(
            settingsCatalogStore,
            CatalogUpdater(
                settingsCatalogStore,
                catalogReader,
                emptyList()
            )
        )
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

    private fun createHome(
        savedState: SavedStateHandle = SavedStateHandle(),
        resumeSource: ResumeSource = ResumeSource { flowOf(null) }
    ): StoredHomeViewModel {
        val viewModel = StoredHomeViewModel(
            gateway = gateway,
            refresh = refresh,
            reads = reads,
            network = network,
            resumeSource = resumeSource,
            settings = settings,
            sourceCatalog = sourceCatalog,
            catalog = settingsCatalog,
            savedState = savedState,
            appScope = appScope,
            library = library,
            sourceHealth = SourceHealthRepository(
                database,
                CatalogStore(
                    database,
                    File(settingsFile.parent, "catalog-test"),
                    PackagedBundle.None
                ),
                Clock { NOW }
            )
        )
        createdViewModels += viewModel
        return viewModel
    }

    private fun signedBundle(recommended: Set<String>, version: Int): SignedBundle {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val packaged = requireNotNull(CatalogPackagedBundle(context.assets).read())
        val root = kotlinx.serialization.json.Json.parseToJsonElement(
            packaged.bytes.toString(Charsets.UTF_8)
        ).jsonObject
        val tables = JsonObject(
            root.getValue("tables").jsonObject +
                (
                    "recommended" to JsonObject(
                        mapOf("en" to JsonArray(recommended.map(::JsonPrimitive)))
                    )
                    )
        )
        val bytes = JsonObject(
            root + mapOf(
                "key_id" to JsonPrimitive(TEST_CATALOG_KEY),
                "version" to JsonPrimitive(version),
                "tables" to tables
            )
        ).toString().toByteArray(Charsets.UTF_8)
        val signer = Signature.getInstance("Ed25519")
        signer.initSign(catalogKey.private)
        signer.update(bytes)
        val signature = Base64.getEncoder().encodeToString(signer.sign())
        return SignedBundle(
            bytes,
            "Ed25519\n$TEST_CATALOG_KEY\n$signature\n".toByteArray(Charsets.US_ASCII)
        )
    }

    @Test
    fun `first start opens home and refreshes all sources once quietly`() = runTest {
        settings.setSourceChoice("en", SourceChoice.All)
        val entry = ResumeEntry(testStoredStory("resume-1").toArticleEntity(), 0.4f)
        val viewModel = createHome(resumeSource = ResumeSource { flowOf(entry) })
        runCurrent()

        assertEquals(1, gateway.opens.size)
        val request = gateway.opens.single()
        assertEquals(FeedRequest.DEFAULT_SLOT, request.slot)
        assertEquals(FeedScreen.HOME, request.screen)
        assertEquals("en", request.language)
        assertNull(request.selectedSources)
        assertEquals(false, request.hideRead)
        assertNull(request.restoreArticleId)
        assertEquals(1, gateway.handles.size)

        assertEquals(1, refresh.requests.size)
        val refreshRequest = refresh.requests.single()
        assertEquals("en", refreshRequest.language)
        assertNull(refreshRequest.sourceIds)
        assertTrue(refreshRequest.foreground)
        assertFalse(refreshRequest.force)
        assertEquals(NetworkState.READY, refreshRequest.network)
        assertEquals(1, gateway.handles.single().syncArrivalsCount)

        val state = viewModel.state.value
        assertEquals(Language.En, state.language)
        assertTrue(state.sources.any { it.id == "derana" })
        assertEquals(SourceChoice.All, state.sourceChoice)
        assertTrue(state.selectedIds.isEmpty())
        assertFalse(state.hideRead)
        assertEquals(FeedDensity.Comfortable, state.density)
        assertEquals(NetworkState.READY, viewModel.feedState.value.network)
        assertEquals(entry, viewModel.resume.value)
    }

    @Test
    fun `home actions update the feed request and reach the handle`() = runTest {
        settings.setSourceChoice("en", SourceChoice.All)
        val viewModel = createHome()
        runCurrent()
        val handle = gateway.handles.single()
        gateway.handles.clear()
        refresh.requests.clear()
        handle.actions.clear()
        handle.reconfigurations.clear()

        val pullsBeforeFilter = handle.pullRefreshCount
        val syncsBeforeFilter = handle.syncArrivalsCount
        viewModel.toggleSource("derana")
        runCurrent()
        assertEquals(setOf("derana"), viewModel.state.value.selectedIds)
        assertEquals(setOf("derana"), viewModel.state.value.feedSourceIds)
        assertEquals(setOf("derana"), handle.reconfigurations.last().selectedSources)
        assertEquals(setOf("derana"), refresh.requests.last().sourceIds)
        assertFalse(refresh.requests.last().force)
        assertEquals(pullsBeforeFilter, handle.pullRefreshCount)
        assertEquals(syncsBeforeFilter + 1, handle.syncArrivalsCount)

        viewModel.clearSources()
        runCurrent()
        assertTrue(viewModel.state.value.selectedIds.isEmpty())
        assertNull(handle.reconfigurations.last().selectedSources)
        assertNull(refresh.requests.last().sourceIds)
        assertFalse(refresh.requests.last().force)
        assertEquals(pullsBeforeFilter, handle.pullRefreshCount)
        assertEquals(syncsBeforeFilter + 2, handle.syncArrivalsCount)

        val refreshCountBeforeHide = refresh.requests.size
        viewModel.setHideRead(true)
        runCurrent()
        assertTrue(viewModel.state.value.hideRead)
        assertTrue(handle.reconfigurations.last().hideRead == true)
        assertEquals(refreshCountBeforeHide, refresh.requests.size)

        settings.setFeedDensity(FeedDensity.Compact)
        runCurrent()
        assertEquals(FeedDensity.Compact, viewModel.state.value.density)

        val pullsBefore = handle.pullRefreshCount
        viewModel.refreshFeed()
        runCurrent()
        assertTrue(refresh.requests.last().force)
        assertTrue(refresh.requests.last().foreground)
        assertEquals(pullsBefore + 1, handle.pullRefreshCount)

        viewModel.loadOlder()
        viewModel.retryFooter()
        viewModel.keepLooking()
        viewModel.showSaved()
        viewModel.releaseHeld()
        viewModel.syncArrivals()
        viewModel.onPause()
        viewModel.onResume()
        val scroll = FeedScroll(
            firstVisibleId = "story-9",
            lastVisibleId = "story-10",
            atTop = false,
            visibleArticleIds = listOf("story-9", "story-10")
        )
        val scrollSaved = SavedStateHandle()
        val scrollable = createHome(savedState = scrollSaved)
        runCurrent()
        val scrollHandle = gateway.handles.last()
        scrollHandle.actions.clear()
        scrollable.onScroll(scroll)
        runCurrent()
        assertEquals(listOf(scroll), scrollHandle.scrolls)
        assertEquals("story-9", scrollSaved.get<String>(FeedSavedKeys.LAST_STORY_ID))
        scrollable.onScroll(FeedScroll(atTop = true))
        assertNull(scrollSaved.get<String>(FeedSavedKeys.LAST_STORY_ID))
        runCurrent()

        val arrivalsBefore = handle.syncArrivalsCount
        refresh.requests.clear()
        viewModel.refreshArrivals()
        runCurrent()
        assertFalse(refresh.requests.single().foreground)
        assertFalse(refresh.requests.single().force)
        assertEquals(arrivalsBefore + 1, handle.syncArrivalsCount)

        refresh.result = Result.failure(IllegalStateException("failed"))
        viewModel.refreshFeed()
        runCurrent()
        assertTrue(viewModel.state.value.refreshFailed)
        assertTrue(viewModel.feedState.value.refreshFailed)
        viewModel.consumeRefreshFailure()
        runCurrent()
        assertFalse(viewModel.state.value.refreshFailed)
        refresh.result = Result.success(RefreshReport(stories = 1))

        network.set(NetworkState.MOBILE_DATA_OFF)
        runCurrent()
        assertEquals(NetworkState.MOBILE_DATA_OFF, viewModel.feedState.value.network)
        assertTrue(viewModel.feedState.value.blocked)
        network.set(NetworkState.READY)
        runCurrent()
        assertEquals(NetworkState.READY, viewModel.feedState.value.network)

        val item = testStoredStory("story-9").toFeedItem(false)
        viewModel.openMenu(item)
        assertEquals("story-9", viewModel.menu.article.value?.id)

        scrollHandle.positionResult = 4
        assertEquals(4, scrollable.positionOf("story-9"))
        assertEquals(listOf("story-9"), scrollHandle.positionCalls)

        val actionNames = handle.actions.toSet()
        assertTrue(
            actionNames.containsAll(
                listOf(
                    "loadOlder",
                    "retry",
                    "keepLooking",
                    "showSaved",
                    "releaseHeld",
                    "syncArrivals",
                    "onPause",
                    "onResume"
                )
            )
        )
    }

    @Test
    fun `source choices configure home and an explicit All means every source`() = runTest {
        val viewModel = createHome()
        runCurrent()
        assertEquals(SourceChoice.Recommended, viewModel.state.value.sourceChoice)
        assertEquals(setOf("derana"), viewModel.state.value.feedSourceIds)

        val handle = gateway.handles.single()
        handle.reconfigurations.clear()
        refresh.requests.clear()
        settings.setSourceChoice("en", SourceChoice.All)
        runCurrent()
        assertEquals(SourceChoice.All, viewModel.state.value.sourceChoice)
        assertNull(viewModel.state.value.feedSourceIds)
        assertTrue(
            viewModel.state.value.sources.map { it.id }.toSet()
                .containsAll(listOf("aljazeera", "bbc", "derana"))
        )
        assertNull(handle.reconfigurations.last().selectedSources)
        assertNull(refresh.requests.last().sourceIds)

        handle.reconfigurations.clear()
        refresh.requests.clear()
        settings.setSourceChoice("en", SourceChoice.Only(setOf("bbc", "derana")))
        runCurrent()
        assertEquals(SourceChoice.Only(setOf("bbc", "derana")), viewModel.state.value.sourceChoice)
        assertEquals(setOf("bbc", "derana"), viewModel.state.value.feedSourceIds)
        assertEquals(setOf("bbc", "derana"), handle.reconfigurations.last().selectedSources)
        assertEquals(setOf("bbc", "derana"), refresh.requests.last().sourceIds)
    }

    @Test
    fun `a changed recommendation reconfigures and quietly refreshes Recommended exactly once`() =
        runTest {
            val viewModel = createHome()
            runCurrent()
            val handle = gateway.handles.single()
            handle.reconfigurations.clear()
            refresh.requests.clear()

            assertTrue(
                runBlocking(Dispatchers.IO) {
                    settingsCatalogStore.install(signedBundle(setOf("bbc"), 2))
                } is CatalogInstall.Activated
            )
            runCurrent()

            assertEquals(setOf("bbc"), viewModel.state.value.recommendedIds)
            assertEquals(1, handle.reconfigurations.size)
            assertEquals(setOf("bbc"), handle.reconfigurations.single().selectedSources)
            assertEquals(1, refresh.requests.size)
            assertEquals(setOf("bbc"), refresh.requests.single().sourceIds)
            assertFalse(refresh.requests.single().force)
        }

    @Test
    fun `a changed recommendation does not refresh All or Only`() = runTest {
        settings.setSourceChoice("en", SourceChoice.All)
        val allViewModel = createHome()
        runCurrent()
        val allHandle = gateway.handles.single()
        allHandle.reconfigurations.clear()
        refresh.requests.clear()
        runBlocking(Dispatchers.IO) {
            settingsCatalogStore.install(signedBundle(setOf("bbc"), 2))
        }
        runCurrent()
        assertTrue(allHandle.reconfigurations.isEmpty())
        assertTrue(refresh.requests.isEmpty())

        settings.setSourceChoice("en", SourceChoice.Only(setOf("bbc")))
        val onlyViewModel = createHome()
        runCurrent()
        val onlyHandle = gateway.handles.last()
        onlyHandle.reconfigurations.clear()
        refresh.requests.clear()
        runBlocking(Dispatchers.IO) {
            settingsCatalogStore.install(signedBundle(setOf("derana"), 3))
        }
        runCurrent()
        assertTrue(onlyHandle.reconfigurations.isEmpty())
        assertTrue(refresh.requests.isEmpty())
        allViewModel.viewModelScope.cancel()
        onlyViewModel.viewModelScope.cancel()
    }

    @Test
    fun `a new bundle with the same recommendation does nothing`() = runTest {
        val viewModel = createHome()
        runCurrent()
        val handle = gateway.handles.single()
        handle.reconfigurations.clear()
        refresh.requests.clear()

        runBlocking(Dispatchers.IO) {
            settingsCatalogStore.install(signedBundle(setOf("derana"), 2))
        }
        runCurrent()

        assertTrue(handle.reconfigurations.isEmpty())
        assertTrue(refresh.requests.isEmpty())
        assertEquals(setOf("derana"), viewModel.state.value.recommendedIds)
    }

    @Test
    fun `changing language reconfigures and refreshes with the new language`() = runTest {
        val viewModel = createHome()
        runCurrent()
        val handle = gateway.handles.single()
        handle.reconfigurations.clear()
        refresh.requests.clear()

        settings.setLanguage("si")
        runCurrent()

        val reconfigured = handle.reconfigurations.last()
        assertEquals("si", reconfigured.language)
        assertNull(reconfigured.selectedSources)
        assertEquals(Language.Si, viewModel.state.value.language)
        val sourceIds = viewModel.state.value.sources.map { it.id }
        assertTrue(sourceIds.containsAll(listOf("bbc", "derana")))
        assertFalse(sourceIds.contains("aljazeera"))
        assertEquals("si", refresh.requests.last().language)
        assertFalse(refresh.requests.last().force)
        assertEquals(0, handle.pullRefreshCount)
    }

    @Test
    fun `rapid source changes coalesce to the latest selection`() = runTest {
        settings.setSourceChoice("en", SourceChoice.All)
        val viewModel = createHome()
        runCurrent()
        val handle = gateway.handles.single()
        handle.reconfigurations.clear()
        refresh.requests.clear()

        viewModel.toggleSource("derana")
        viewModel.toggleSource("bbc")
        runCurrent()

        assertEquals(setOf("derana", "bbc"), viewModel.state.value.selectedIds)
        assertEquals(setOf("derana", "bbc"), handle.reconfigurations.last().selectedSources)
        assertTrue(handle.reconfigurations.none { it.selectedSources == setOf("derana") })
        assertTrue(refresh.requests.none { it.sourceIds == setOf("derana") })
    }

    @Test
    fun `refresh failure keeps stories and clears on consume`() = runTest {
        val viewModel = createHome()
        runCurrent()
        val handle = gateway.handles.single()
        handle.publishState { it.copy(totalVisible = 3, loadedCount = 3) }
        runCurrent()
        refresh.result = Result.success(
            RefreshReport(pipelines = 1, visited = 1, failures = listOf("p"))
        )
        handle.actions.clear()

        viewModel.refreshFeed()
        runCurrent()

        assertEquals(3, viewModel.feedState.value.loadedCount)
        assertEquals(3, handle.state.value.loadedCount)
        assertTrue(viewModel.feedState.value.refreshFailed)
        assertTrue(viewModel.state.value.refreshFailed)
        assertEquals(0, handle.pullRefreshCount)

        viewModel.consumeRefreshFailure()
        runCurrent()
        assertFalse(viewModel.state.value.refreshFailed)
    }

    @Test
    fun `clearing the view model store closes the feed handle`() = runTest {
        val store = ViewModelStore()
        val provider = ViewModelProvider(
            store,
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    createHome() as T
            }
        )
        val viewModel = provider[StoredHomeViewModel::class.java]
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
    fun `fresh start and restored saved state open cleanly after process death`() = runTest {
        val fresh = createHome(SavedStateHandle())
        runCurrent()
        assertNull(gateway.opens.last().restoreArticleId)

        val firstSaved = SavedStateHandle()
        val first = createHome(
            savedState = firstSaved,
            resumeSource = ResumeSource { flowOf(null) }
        )
        runCurrent()
        val scroll = FeedScroll(
            firstVisibleId = "story-77",
            lastVisibleId = "story-78",
            atTop = false,
            visibleArticleIds = listOf("story-77", "story-78")
        )
        first.onScroll(scroll)
        runCurrent()
        assertEquals("story-77", firstSaved.get<String>(FeedSavedKeys.LAST_STORY_ID))

        first.viewModelScope.cancel()
        gateway.opens.clear()
        gateway.handles.clear()
        val restored = createHome(
            savedState = SavedStateHandle(
                mapOf(FeedSavedKeys.LAST_STORY_ID to "story-77")
            )
        )
        runCurrent()

        val restoredOpen = gateway.opens.single()
        assertEquals(FeedRequest.DEFAULT_SLOT, restoredOpen.slot)
        assertEquals("story-77", restoredOpen.restoreArticleId)
        assertEquals(Language.En, restored.state.value.language)
        assertEquals(1, gateway.handles.size)
    }

    @Test
    fun `offline blocks refresh and recovers when the network returns`() = runTest {
        assertHomeNetworkBlocked(NetworkState.OFFLINE)
    }

    @Test
    fun `mobile data off blocks refresh and recovers when the network returns`() = runTest {
        assertHomeNetworkBlocked(NetworkState.MOBILE_DATA_OFF)
    }

    @Test
    fun `Data Saver blocks refresh and recovers when the network returns`() = runTest {
        assertHomeNetworkBlocked(NetworkState.DATA_SAVER)
    }

    private suspend fun kotlinx.coroutines.test.TestScope.assertHomeNetworkBlocked(
        blocked: NetworkState
    ) {
        network.set(blocked)
        val viewModel = createHome()
        runCurrent()

        val handle = gateway.handles.single()
        assertEquals(blocked, viewModel.feedState.value.network)
        assertTrue(viewModel.feedState.value.blocked)
        assertEquals(FooterState.Blocked(blocked), viewModel.feedState.value.footer)
        assertTrue(viewModel.feedState.value.canShowSaved)
        assertTrue(refresh.requests.isEmpty())

        viewModel.refreshFeed()
        viewModel.refreshArrivals()
        runCurrent()
        assertTrue(refresh.requests.isEmpty())
        assertFalse(viewModel.feedState.value.refreshFailed)
        assertFalse(viewModel.state.value.refreshing)
        assertEquals(0, handle.pullRefreshCount)
        assertEquals(0, handle.syncArrivalsCount)

        network.set(NetworkState.READY)
        runCurrent()
        val ready = viewModel.feedState.value
        assertEquals(NetworkState.READY, ready.network)
        assertFalse(ready.blocked)
        assertEquals(FooterState.None, ready.footer)
        assertFalse(ready.canShowSaved)
        assertEquals(1, refresh.requests.size)

        viewModel.refreshFeed()
        runCurrent()
        assertEquals(2, refresh.requests.size)
        assertEquals(1, handle.pullRefreshCount)
    }

    private companion object {
        const val TEST_CATALOG_KEY = "home-test-catalog"
        const val NOW = 1_800_000_000_000L
    }
}
