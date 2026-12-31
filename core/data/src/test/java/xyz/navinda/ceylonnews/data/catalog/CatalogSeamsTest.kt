package xyz.navinda.ceylonnews.data.catalog

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.time.Duration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.settings.SettingsRepository
import xyz.navinda.ceylonnews.data.store.NewsDatabase
import xyz.navinda.ceylonnews.data.store.deleteTestDatabase
import xyz.navinda.ceylonnews.data.store.openTestDatabase
import xyz.navinda.ceylonnews.data.time.Clock
import xyz.navinda.ceylonnews.ingest.recipe.EngineLevel
import xyz.navinda.ceylonnews.ingest.recipe.Fetch
import xyz.navinda.ceylonnews.ingest.recipe.History
import xyz.navinda.ceylonnews.ingest.recipe.HistoryList
import xyz.navinda.ceylonnews.ingest.recipe.HistoryParse
import xyz.navinda.ceylonnews.ingest.recipe.Pager
import xyz.navinda.ceylonnews.ingest.recipe.Parse
import xyz.navinda.ceylonnews.ingest.recipe.ParseAs
import xyz.navinda.ceylonnews.ingest.recipe.PipelineState
import xyz.navinda.ceylonnews.ingest.recipe.Recipe

/**
 * The catalog seams cleanup and reset are given: every listed pipeline whatever its status,
 * the order slack from the recipe in use, and the reset actions. A catalog with no bundle
 * reports null rather than an empty list, so cleanup removes nothing.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class CatalogSeamsTest {
    private val databaseFile = File("build/tmp/catalog-seams/database.db")
    private val catalogDirectory = File("build/tmp/catalog-seams/files")
    private val settingsFile = File("build/tmp/catalog-seams/settings.preferences_pb")
    private lateinit var database: NewsDatabase
    private lateinit var settingsStore: DataStore<Preferences>

    @Before
    fun setUp() {
        deleteTestDatabase(databaseFile)
        catalogDirectory.deleteRecursively()
        settingsFile.delete()
        database = openTestDatabase(databaseFile)
        settingsStore = PreferenceDataStoreFactory.create(produceFile = { settingsFile })
    }

    @After
    fun tearDown() {
        database.close()
        deleteTestDatabase(databaseFile)
        catalogDirectory.deleteRecursively()
        settingsFile.delete()
    }

    @Test
    fun `every listed pipeline is kept whatever its status`() = runTest {
        val packaged = CatalogSigning.signed(catalogBundle(1, listOf(catalogPipeline("ada/en"))))
        val store = store(packaged)
        store.load()
        val offered = CatalogSigning.signed(
            catalogBundle(
                2,
                listOf(
                    catalogPipeline("ada/en", recipe = pagesRecipe(15)),
                    catalogPipeline("paused/en", state = PipelineState.PAUSED),
                    catalogPipeline("wait/en", minEngine = EngineLevel.CURRENT + 1)
                )
            )
        )
        assertEquals(CatalogInstall.Activated(2), store.install(offered))

        val listed = store.listedPipelineIds()

        assertEquals(setOf("ada/en", "paused/en", "wait/en"), listed)
        val state = checkNotNull(store.state.value)
        assertEquals(
            setOf("paused/en", "wait/en"),
            state.pipelines
                .filter { it.status != CatalogStatus.ACTIVE }
                .map { it.id }
                .toSet()
        )
    }

    @Test
    fun `order slack comes from the pages recipe of each pipeline`() = runTest {
        val store = store(
            CatalogSigning.signed(
                catalogBundle(
                    1,
                    listOf(
                        catalogPipeline("ada/en", recipe = pagesRecipe(15)),
                        catalogPipeline("news/en", recipe = pagesRecipe(5)),
                        catalogPipeline(
                            "paused/en",
                            recipe = pagesRecipe(2),
                            state = PipelineState.PAUSED,
                            reason = "the publisher asked to pause"
                        )
                    )
                )
            )
        )

        assertEquals(Duration.ofMinutes(15), store.orderSlack("ada/en"))
        assertEquals(Duration.ofMinutes(5), store.orderSlack("news/en"))
        assertEquals(Duration.ofMinutes(2), store.orderSlack("paused/en"))
        assertEquals(Duration.ZERO, store.orderSlack("missing/en"))
    }

    @Test
    fun `a catalog without a bundle lists nothing and has no slack`() = runTest {
        val store = store(null)

        assertNull(store.listedPipelineIds())
        assertEquals(Duration.ZERO, store.orderSlack("ada/en"))
        assertTrue(store.load().pipelines.isEmpty())
    }

    @Test
    fun `the catalog reset action drops the stored bundle`() = runTest {
        val packaged = CatalogSigning.signed(catalogBundle(1, listOf(catalogPipeline("ada/en"))))
        val store = store(packaged)
        store.load()
        val offered = CatalogSigning.signed(
            catalogBundle(2, listOf(catalogPipeline("ada/en"), catalogPipeline("beta/en")))
        )
        assertEquals(CatalogInstall.Activated(2), store.install(offered))

        CatalogResetAction(store).reset()

        val state = store.load()
        assertEquals(1, state.version)
        assertNull(state.downloadedVersion)
        assertEquals(1, state.pipelines.size)
        assertNull(database.catalogStateDao().read()?.downloaded)
    }

    @Test
    fun `the settings reset action clears stored choices`() = runTest {
        val settings = SettingsRepository(settingsStore)
        settings.setLanguage("si")
        settings.setHideRead(true)
        assertEquals("si", settings.current().language)

        SettingsResetAction(settings).reset()

        assertNull(settings.current().language)
        assertEquals(false, settings.current().hideRead)
    }

    private fun store(packaged: SignedBundle?): CatalogStore = CatalogStore(
        database,
        catalogDirectory,
        PackagedBundle { packaged },
        CatalogSigning.reader(),
        SourceSelectionMover.None,
        RecipeChangeApplier.None,
        Clock { 1_000L },
        Dispatchers.IO
    )

    /** The catalog recipe with a numeric list that allows [slack] minutes of disorder. */
    private fun pagesRecipe(slack: Int): Recipe = catalogRecipe().copy(
        history = History.Pages(
            fetch = Fetch(url = "https://ada.example/news?offset={offset:number}"),
            parse = HistoryParse.Given(Parse(kind = ParseAs.RSS)),
            lists = listOf(HistoryList(id = "main")),
            pager = Pager.Offset(step = 20),
            orderSlackMinutes = slack
        )
    )
}
