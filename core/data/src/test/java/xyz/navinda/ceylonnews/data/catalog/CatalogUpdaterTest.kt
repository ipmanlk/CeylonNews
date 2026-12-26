package xyz.navinda.ceylonnews.data.catalog

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.store.NewsDatabase
import xyz.navinda.ceylonnews.data.store.deleteTestDatabase
import xyz.navinda.ceylonnews.data.store.openTestDatabase
import xyz.navinda.ceylonnews.ingest.recipe.PipelineState

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class CatalogUpdaterTest {
    private val databaseFile = File("build/tmp/catalog-updater/database.db")
    private val catalogDirectory = File("build/tmp/catalog-updater/files")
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
    fun `one address activates a higher bundle and records checked and updated separately`() =
        runTest {
            val store = store(v1())
            store.load()
            val server = server()
            val next = CatalogSigning.signed(
                catalogBundle(
                    2,
                    updateUrls = emptyList(),
                    pipelines = listOf(catalogPipeline("ada/en"), catalogPipeline("beta/en"))
                )
            )
            server.deliver(next)
            clock.nowMillis = 2_000L
            val updater = updater(store, listOf(server.address))

            val result = updater.check(CatalogUpdateTrigger.ON_DEMAND)

            assertEquals(CatalogUpdateResult.Updated(2), result)
            assertEquals(2, store.state.value?.version)
            val row = checkNotNull(database.catalogStateDao().read())
            assertEquals(2_000L, row.checkedAt)
            assertEquals(2_000L, row.updatedAt)
            assertNull(row.lastError)
            assertEquals("/bundle.json", server.requests[0].url.encodedPath)
            assertEquals(
                "/signatures/${catalogSha256Hex(next.bytes)}.sig",
                server.requests[1].url.encodedPath
            )
        }

    @Test
    fun `same version is success and leaves the update time alone`() = runTest {
        val store = store(v1())
        store.load()
        val server = server()
        server.deliver(v1(), etag = "\"version-1\"")
        clock.nowMillis = 2_000L
        val updater = updater(store, listOf(server.address))

        val result = updater.check()

        assertEquals(CatalogUpdateResult.UpToDate(1), result)
        assertEquals(1, store.state.value?.version)
        val row = checkNotNull(database.catalogStateDao().read())
        assertEquals(2_000L, row.checkedAt)
        assertEquals(1_000L, row.updatedAt)
        assertNull(row.lastError)
        val bookkeeping = CatalogUpdateBookkeepingCodec.decode(row.etags)
        assertEquals("\"version-1\"", bookkeeping.etags[server.address])
    }

    @Test
    fun `older version is ignored and recorded without changing the catalog`() = runTest {
        val store = store(v1())
        store.load()
        store.install(v2())
        database.close()
        database = openTestDatabase(databaseFile)
        val reopened = store(v1())
        val server = server()
        server.deliver(v1())
        clock.nowMillis = 2_000L
        val updater = updater(reopened, listOf(server.address))

        val result = updater.check()

        assertEquals(CatalogUpdateResult.OlderIgnored(1, 2), result)
        assertEquals(2, reopened.state.value?.version)
        val row = checkNotNull(database.catalogStateDao().read())
        assertEquals(2_000L, row.checkedAt)
        assertNotNull(row.lastError)
        assertTrue(checkNotNull(row.lastError).contains("older version 1"))
        assertTrue(checkNotNull(row.lastError).contains(server.address).not())
    }

    @Test
    fun `two addresses use the highest valid version instead of stopping at the first`() =
        runTest {
            val store = store(v1())
            store.load()
            val first = server()
            val second = server()
            first.deliver(v2())
            second.deliver(v3())
            clock.nowMillis = 2_000L
            val updater = updater(store, listOf(first.address, second.address))

            val result = updater.check()

            assertEquals(CatalogUpdateResult.Updated(3), result)
            assertEquals(3, store.state.value?.version)
            assertEquals(1, first.bundleRequests().size)
            assertEquals(1, second.bundleRequests().size)
            assertEquals(1, first.signatureRequests().size)
            assertEquals(1, second.signatureRequests().size)
        }

    @Test
    fun `the active bundle update addresses are asked before the compiled ones`() = runTest {
        val first = server()
        val packaged = CatalogSigning.signed(
            catalogBundle(
                1,
                updateUrls = listOf(first.address),
                pipelines = listOf(catalogPipeline("ada/en"))
            )
        )
        val store = store(packaged)
        store.load()
        first.deliver(v1())
        val second = server()
        second.deliver(v3())
        val updater = updater(store, listOf(second.address))

        val result = updater.check()

        assertEquals(CatalogUpdateResult.Updated(3), result)
        assertEquals(1, first.bundleRequests().size)
        assertEquals(1, second.bundleRequests().size)
        assertEquals(3, store.state.value?.version)
    }

    @Test
    fun `a down first address still asks the second and activates its newer bundle`() =
        runTest {
            val store = store(v1())
            store.load()
            val dead = closedAddress()
            val second = server()
            second.deliver(v2())
            clock.nowMillis = 2_000L
            val updater = updater(store, listOf(dead, second.address))

            val result = updater.check()

            assertEquals(CatalogUpdateResult.Updated(2), result)
            assertEquals(2, store.state.value?.version)
            assertEquals(1, second.bundleRequests().size)
            assertTrue(
                checkNotNull(database.catalogStateDao().read()).lastError.orEmpty().isNotBlank()
            )
        }

    @Test
    fun `a first address stuck on an unchanged bundle still sees the second address`() =
        runTest {
            val store = store(v1())
            store.load()
            val first = server()
            val second = server()
            first.deliver(v2(), etag = "\"first-v2\"")
            second.deliver(v2(), etag = "\"second-v2\"")
            val updater = updater(store, listOf(first.address, second.address))

            assertEquals(CatalogUpdateResult.Updated(2), updater.check())

            second.deliver(v3(), etag = "\"second-v3\"")
            val result = updater.check()

            assertEquals(CatalogUpdateResult.Updated(3), result)
            assertEquals(3, store.state.value?.version)
            assertEquals(2, first.bundleRequests().size)
            assertEquals("\"first-v2\"", first.bundleRequests()[1].headers["If-None-Match"])
            assertEquals(2, second.bundleRequests().size)
        }

    @Test
    fun `an old first address and a damaged first address never hide the second`() =
        runTest {
            val store = store(v2())
            store.load()
            val old = server()
            val second = server()
            old.deliver(v1())
            second.deliver(v3())
            val updater = updater(store, listOf(old.address, second.address))

            assertEquals(CatalogUpdateResult.Updated(3), updater.check())
            assertEquals(3, store.state.value?.version)
            val olderError = checkNotNull(database.catalogStateDao().read()).lastError
            assertTrue(checkNotNull(olderError).contains("older version 1"))

            val damaged = server()
            damaged.deliver(
                SignedBundle(
                    "not a signed bundle".toByteArray(),
                    "also not a signature".toByteArray()
                )
            )
            val fourth = server()
            fourth.deliver(v4())
            val secondUpdater = updater(store, listOf(damaged.address, fourth.address))

            assertEquals(CatalogUpdateResult.Updated(4), secondUpdater.check())
            assertEquals(4, store.state.value?.version)
            val damagedError = checkNotNull(database.catalogStateDao().read()).lastError
            assertTrue(checkNotNull(damagedError).contains("damaged bundle"))
        }

    @Test
    fun `a future check time still lets the next automatic check run after the clock moves back`() =
        runTest {
            val store = store(v1())
            store.load()
            val server = server()
            server.deliver(v1())
            val updater = updater(store, listOf(server.address))
            clock.nowMillis = 10 * 60 * 60 * 1000L
            assertEquals(
                CatalogUpdateResult.UpToDate(1),
                updater.check(CatalogUpdateTrigger.APP_OPEN)
            )

            clock.nowMillis = 2 * 60 * 60 * 1000L
            server.deliver(v2())
            assertEquals(
                CatalogUpdateResult.Updated(2),
                updater.check(CatalogUpdateTrigger.APP_OPEN)
            )
        }

    @Test
    fun `an app address counts even when the bundle lists none`() = runTest {
        val store = store(v1())
        store.load()
        val server = server()

        assertTrue(updater(store, listOf(server.address)).hasAnyAddress())
    }

    @Test
    fun `no address in the app or the bundle means no check can run`() = runTest {
        val store = store(v1())
        store.load()

        assertFalse(updater(store, emptyList()).hasAnyAddress())
    }

    private fun v1(): SignedBundle = CatalogSigning.signed(
        catalogBundle(
            1,
            updateUrls = emptyList(),
            pipelines = listOf(catalogPipeline("ada/en"))
        )
    )

    private fun v2(): SignedBundle = CatalogSigning.signed(
        catalogBundle(
            2,
            updateUrls = emptyList(),
            pipelines = listOf(catalogPipeline("ada/en"), catalogPipeline("beta/en"))
        )
    )

    private fun v3(): SignedBundle = CatalogSigning.signed(
        catalogBundle(
            3,
            updateUrls = emptyList(),
            pipelines = listOf(
                catalogPipeline("ada/en"),
                catalogPipeline("beta/en"),
                catalogPipeline("gamma/en")
            )
        )
    )

    private fun v4(): SignedBundle = CatalogSigning.signed(
        catalogBundle(
            4,
            updateUrls = emptyList(),
            pipelines = listOf(
                catalogPipeline("ada/en"),
                catalogPipeline("beta/en"),
                catalogPipeline("gamma/en", state = PipelineState.PAUSED, reason = "paused")
            )
        )
    )

    private fun server(): AddressServer = AddressServer().start().also { servers += it }

    private fun store(packaged: SignedBundle): CatalogStore = CatalogStore(
        database,
        catalogDirectory,
        PackagedBundle { packaged },
        CatalogSigning.reader(),
        clock = clock,
        dispatcher = Dispatchers.IO
    )

    private fun updater(store: CatalogStore, addresses: List<String>): CatalogUpdater =
        CatalogUpdater(
            store = store,
            reader = CatalogSigning.reader(),
            addresses = addresses,
            clock = clock,
            allowLocalHttp = true,
            dispatcher = Dispatchers.IO
        )
}
