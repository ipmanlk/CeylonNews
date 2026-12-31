package xyz.navinda.ceylonnews.data.catalog

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.diagnostics.BrowserRequestCounts
import xyz.navinda.ceylonnews.data.diagnostics.SourceDiagnostics
import xyz.navinda.ceylonnews.data.store.NewsDatabase
import xyz.navinda.ceylonnews.data.store.deleteTestDatabase
import xyz.navinda.ceylonnews.data.store.openTestDatabase

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class SourceSettingsRefreshTest {
    private val databaseFile = File("build/tmp/source-settings/database.db")
    private val catalogDirectory = File("build/tmp/source-settings/files")
    private lateinit var database: NewsDatabase
    private lateinit var clock: MutableClock
    private val servers = mutableListOf<AddressServer>()

    @Before
    fun setUp() {
        deleteTestDatabase(databaseFile)
        catalogDirectory.deleteRecursively()
        database = openTestDatabase(databaseFile)
        clock = MutableClock(1_000L)
    }

    @After
    fun tearDown() {
        servers.forEach { it.close() }
        database.close()
        deleteTestDatabase(databaseFile)
        catalogDirectory.deleteRecursively()
    }

    @Test
    fun `check now installs a newer bundle and the report follows without a reload`() = runTest {
        val store = store()
        store.load()
        val diagnostics = SourceDiagnostics(database, store, clock, BrowserRequestCounts.None)
        val before = diagnostics.snapshot(
            appOpen = true,
            userIntervalMinutes = 60,
            enabledPipelineIds = setOf("ada/en")
        )
        assertEquals(1, before.bundleVersion)
        assertEquals(listOf("ada/en"), before.pipelines.map { it.pipelineId })
        assertEquals(1, store.state.value?.version)
        assertEquals(listOf("ada"), store.state.value?.sources?.map { it.id })

        val server = AddressServer().start().also { servers += it }
        server.deliver(
            CatalogSigning.signed(
                catalogBundle(
                    2,
                    listOf(catalogPipeline("ada/en", "Ada"), catalogPipeline("beta/si", "Beta"))
                )
            )
        )
        clock.nowMillis = 2_000L
        val updater = CatalogUpdater(
            store = store,
            reader = CatalogSigning.reader(),
            addresses = listOf(server.address),
            clock = clock,
            allowLocalHttp = true,
            dispatcher = Dispatchers.IO
        )

        assertEquals(CatalogUpdateResult.Updated(2), updater.check(CatalogUpdateTrigger.ON_DEMAND))

        assertEquals(2, store.state.value?.version)
        assertEquals(listOf("ada", "beta"), store.state.value?.sources?.map { it.id })

        val after = diagnostics.snapshot(
            appOpen = true,
            userIntervalMinutes = 60,
            enabledPipelineIds = setOf("ada/en", "beta/si")
        )
        assertEquals(2, after.bundleVersion)
        assertEquals(2, after.downloadedVersion)
        assertEquals(2_000L, after.lastCheckedAt)
        assertEquals(2_000L, after.lastUpdatedAt)
        assertEquals(listOf("ada/en", "beta/si"), after.pipelines.map { it.pipelineId })
        assertTrue(after.pipelines.any { it.sourceId == "beta" })
    }

    private fun store(): CatalogStore = CatalogStore(
        database,
        catalogDirectory,
        PackagedBundle {
            CatalogSigning.signed(catalogBundle(1, listOf(catalogPipeline("ada/en", "Ada"))))
        },
        CatalogSigning.reader(),
        clock = clock,
        dispatcher = Dispatchers.IO
    )
}
