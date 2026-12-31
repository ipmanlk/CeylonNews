package xyz.navinda.ceylonnews.data.catalog

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import mockwebserver3.MockResponse
import mockwebserver3.SocketEffect
import okio.Buffer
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
import xyz.navinda.ceylonnews.ingest.recipe.BundleRules

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class CatalogUpdaterSafetyTest {
    private val databaseFile = File("build/tmp/catalog-updater-safety/database.db")
    private val catalogDirectory = File("build/tmp/catalog-updater-safety/files")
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
    fun `each address sends its own validator and a not modified answer skips the signature`() =
        runTest {
            val store = store(v1())
            store.load()
            val first = server()
            val second = server()
            first.deliver(v2(), etag = "\"first\"")
            second.deliver(v2(), etag = "\"second\"")
            val updater = updater(store, listOf(first.address, second.address))
            assertEquals(CatalogUpdateResult.Updated(2), updater.check())

            val result = updater.check()

            assertEquals(CatalogUpdateResult.UpToDate(2), result)
            assertEquals("\"first\"", first.bundleRequests()[1].headers["If-None-Match"])
            assertEquals("\"second\"", second.bundleRequests()[1].headers["If-None-Match"])
            assertEquals(1, first.signatureRequests().size)
            assertEquals(1, second.signatureRequests().size)
        }

    @Test
    fun `an accepted response without an etag clears the stored validator`() = runTest {
        val store = store(v1())
        store.load()
        val server = server()
        server.deliver(v2(), etag = "\"one\"")
        val updater = updater(store, listOf(server.address))
        assertEquals(CatalogUpdateResult.Updated(2), updater.check())
        server.deliver(v3(), etag = null)

        assertEquals(CatalogUpdateResult.Updated(3), updater.check())

        val row = checkNotNull(database.catalogStateDao().read())
        assertFalse(
            CatalogUpdateBookkeepingCodec.decode(row.etags).etags.containsKey(server.address)
        )
        updater.check()
        assertNull(server.bundleRequests()[2].headers["If-None-Match"])
    }

    @Test
    fun `requests carry no project or device identity and name the exact checksum`() =
        runTest {
            val store = store(v1())
            store.load()
            val server = server()
            val signed = v2()
            server.deliver(signed)
            val updater = updater(store, listOf(server.address))

            updater.check()

            val bundle = server.bundleRequests().single()
            val userAgent = bundle.headers["User-Agent"].orEmpty()
            assertTrue(userAgent.startsWith("Mozilla/5.0 (Linux; Android"))
            assertFalse(userAgent.contains("Ceylon", ignoreCase = true))
            assertNull(bundle.headers["Authorization"])
            assertNull(bundle.headers["Cookie"])
            assertNull(bundle.headers["X-Ceylon-News"])
            assertNull(bundle.url.query)
            assertEquals(
                "/signatures/${catalogSha256Hex(signed.bytes)}.sig",
                server.signatureRequests().single().url.encodedPath
            )
        }

    @Test
    fun `a redirect to another host is refused and never contacted`() = runTest {
        val store = store(v1())
        store.load()
        val target = server()
        target.deliver(v2())
        val redirecting = server()
        redirecting.bundleResponse = {
            MockResponse.Builder()
                .code(302)
                .addHeader("Location", "${target.address}/bundle.json")
                .build()
        }
        val updater = updater(store, listOf(redirecting.address))

        val result = updater.check()

        assertEquals(CatalogUpdateResult.Failed(retryable = false), result)
        assertEquals(0, target.requests.size)
        assertEquals(1, store.state.value?.version)
    }

    @Test
    fun `oversized bundle is refused before its body is read`() = runTest {
        val store = store(v1())
        store.load()
        val server = server()
        server.bundleResponse = {
            MockResponse.Builder()
                .body(Buffer().write(ByteArray(BundleRules.MAX_BYTES + 1)))
                .build()
        }
        val updater = updater(store, listOf(server.address))

        val result = updater.check()

        assertEquals(CatalogUpdateResult.Failed(retryable = false), result)
        assertEquals(1, server.bundleRequests().size)
        assertEquals(0, server.signatureRequests().size)
        assertEquals(1, store.state.value?.version)
        assertNotNull(database.catalogStateDao().read()?.lastError)
    }

    @Test
    fun `an html error page is recorded as a failure without changing the bundle`() = runTest {
        val store = store(v1())
        store.load()
        val server = server()
        val page = "<html><body>Sign in to Wi-Fi</body></html>".toByteArray()
        server.deliver(SignedBundle(page, page))
        val updater = updater(store, listOf(server.address))

        val result = updater.check()

        assertEquals(CatalogUpdateResult.Failed(retryable = false), result)
        assertEquals(1, store.state.value?.version)
        assertNull(database.catalogStateDao().read()?.downloaded)
        val error = checkNotNull(database.catalogStateDao().read()?.lastError)
        assertTrue(error.contains("damaged bundle"))
        assertTrue(error.contains(server.address).not())
    }

    @Test
    fun `a broken signature is recorded without changing the bundle`() = runTest {
        val store = store(v1())
        store.load()
        val server = server()
        val signed = v2()
        server.bundleBytes = signed.bytes
        server.signatureBytes = CatalogSigning.sign("another bundle".toByteArray())
        val updater = updater(store, listOf(server.address))

        val result = updater.check()

        assertEquals(CatalogUpdateResult.Failed(retryable = false), result)
        assertEquals(1, store.state.value?.version)
        assertEquals(1, server.signatureRequests().size)
    }

    @Test
    fun `a missing signature is recorded without leaving a bundle behind`() = runTest {
        val store = store(v1())
        store.load()
        val server = server()
        server.bundleBytes = v2().bytes
        server.signatureBytes = null
        val updater = updater(store, listOf(server.address))

        val result = updater.check()

        assertEquals(CatalogUpdateResult.Failed(retryable = false), result)
        assertEquals(1, store.state.value?.version)
        assertTrue(File(catalogDirectory, "bundles").listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `an interrupted download leaves no stored bundle or bookkeeping change`() = runTest {
        val store = store(v1())
        store.load()
        val server = server()
        val signed = v2()
        server.bundleResponse = {
            MockResponse.Builder()
                .body(Buffer().write(signed.bytes))
                .onResponseBody(SocketEffect.CloseSocket())
                .build()
        }
        val updater = updater(store, listOf(server.address))

        val result = updater.check()

        assertTrue(result is CatalogUpdateResult.Failed)
        assertEquals(1, store.state.value?.version)
        assertTrue(File(catalogDirectory, "bundles").listFiles().orEmpty().isEmpty())
        assertNull(database.catalogStateDao().read()?.downloaded)
        assertNotNull(database.catalogStateDao().read()?.checkedAt)
    }

    @Test
    fun `concurrent triggers share one network check`() = runTest {
        val store = store(v1())
        store.load()
        val server = server()
        server.deliver(v1())
        server.delayMillis = 300
        val updater = updater(store, listOf(server.address))

        val results = coroutineScope {
            listOf(
                async { updater.check(CatalogUpdateTrigger.APP_OPEN) },
                async { updater.check(CatalogUpdateTrigger.ON_DEMAND) }
            ).awaitAll()
        }

        assertEquals(
            listOf(CatalogUpdateResult.UpToDate(1), CatalogUpdateResult.UpToDate(1)),
            results
        )
        assertEquals(1, server.bundleRequests().size)
        assertEquals(1, server.signatureRequests().size)
    }

    @Test
    fun `a refused activation is recorded and not offered again in a loop`() = runTest {
        val packaged = v1()
        val changes = FailingChanges()
        val firstStore = store(packaged, changes)
        firstStore.load()
        val server = server()
        server.deliver(v2())
        val updater = updater(firstStore, listOf(server.address))

        val first = updater.check()

        assertEquals(CatalogUpdateResult.Failed(retryable = false), first)
        assertEquals(1, changes.applied.size)
        val error = checkNotNull(database.catalogStateDao().read()?.lastError)
        assertTrue(error.contains("could not be installed"))

        database.close()
        database = openTestDatabase(databaseFile)
        val reopened = store(packaged, changes)
        val second = updater(reopened, listOf(server.address)).check()

        assertEquals(CatalogUpdateResult.Failed(retryable = false), second)
        assertEquals(1, changes.applied.size)
        assertEquals(1, reopened.state.value?.version)
    }

    @Test
    fun `a failed app open check can try again after fifteen minutes`() = runTest {
        val store = store(v1())
        store.load()
        val server = server()
        server.deliver(v2())
        server.signatureResponse = { MockResponse.Builder().code(503).build() }
        val updater = updater(store, listOf(server.address))

        val failed = updater.check(CatalogUpdateTrigger.APP_OPEN)
        assertEquals(CatalogUpdateResult.Failed(retryable = true), failed)

        clock.nowMillis += 14 * 60 * 1000L
        assertEquals(
            CatalogUpdateResult.Skipped,
            updater.check(CatalogUpdateTrigger.APP_OPEN)
        )

        clock.nowMillis += 60 * 1000L
        server.signatureResponse = null
        val retried = updater.check(CatalogUpdateTrigger.APP_OPEN)

        assertEquals(CatalogUpdateResult.Updated(2), retried)
        assertEquals(2, store.state.value?.version)
    }

    @Test
    fun `app open checks against the last success rather than the last failure`() = runTest {
        val store = store(v1())
        store.load()
        val server = server()
        server.deliver(v1())
        val updater = updater(store, listOf(server.address))
        clock.nowMillis = 1_000L
        assertEquals(CatalogUpdateResult.UpToDate(1), updater.check(CatalogUpdateTrigger.APP_OPEN))

        clock.nowMillis = 2 * 60 * 60 * 1000L
        server.signatureResponse = { MockResponse.Builder().code(503).build() }
        assertEquals(
            CatalogUpdateResult.Failed(retryable = true),
            updater.check(CatalogUpdateTrigger.ON_DEMAND)
        )

        clock.nowMillis = 3 * 60 * 60 * 1000L + 1_000L
        server.signatureResponse = null
        server.deliver(v1())
        assertEquals(CatalogUpdateResult.UpToDate(1), updater.check(CatalogUpdateTrigger.APP_OPEN))
        assertEquals(
            CatalogUpdateResult.Skipped,
            updater.check(CatalogUpdateTrigger.APP_OPEN)
        )
    }

    @Test
    fun `a follower runs the check itself when the owning check is cancelled`() = runTest {
        val store = store(v1())
        store.load()
        val server = server()
        server.deliver(v2())
        server.delayMillis = 300
        val updater = updater(store, listOf(server.address))

        val owner = async(Dispatchers.IO) { updater.check(CatalogUpdateTrigger.ON_DEMAND) }
        awaitBundleRequests(server, 1)
        val follower = async(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
            updater.check(CatalogUpdateTrigger.ON_DEMAND)
        }
        owner.cancel()

        val followerResult = follower.await()
        assertTrue(followerResult is CatalogUpdateResult.Updated)
        assertTrue(server.bundleRequests().size >= 2)
        assertEquals(2, store.state.value?.version)
    }

    @Test
    fun `a follower still stops when it is cancelled itself`() = runTest {
        val store = store(v1())
        store.load()
        val server = server()
        server.deliver(v2())
        server.delayMillis = 300
        val updater = updater(store, listOf(server.address))

        val owner = async(Dispatchers.IO) { updater.check(CatalogUpdateTrigger.ON_DEMAND) }
        awaitBundleRequests(server, 1)
        val follower = async(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
            updater.check(CatalogUpdateTrigger.ON_DEMAND)
        }
        follower.cancel()

        val ownerResult = owner.await()
        assertTrue(ownerResult is CatalogUpdateResult.Updated)
        assertTrue(follower.isCancelled)
        assertEquals(1, server.bundleRequests().size)
        assertEquals(2, store.state.value?.version)
    }

    @Test
    fun `a retry runs when the previous attempt was stopped before any result`() = runTest {
        val store = store(v1())
        store.load()
        val server = server()
        server.deliver(v2())
        server.delayMillis = 300
        val updater = updater(store, listOf(server.address))

        val interrupted = async(Dispatchers.IO) {
            updater.check(CatalogUpdateTrigger.BACKGROUND)
        }
        awaitBundleRequests(server, 1)
        interrupted.cancelAndJoin()

        assertEquals(1, store.state.value?.version)
        server.delayMillis = 0
        server.deliver(v2())
        val retried = updater.check(CatalogUpdateTrigger.BACKGROUND, retry = true)

        assertEquals(CatalogUpdateResult.Updated(2), retried)
        assertEquals(2, store.state.value?.version)
        assertEquals(2, server.bundleRequests().size)
    }

    @Test
    fun `a retry does nothing when another trigger has succeeded since the failure`() = runTest {
        val store = store(v1())
        store.load()
        val server = server()
        server.deliver(v2())
        server.signatureResponse = { MockResponse.Builder().code(503).build() }
        val updater = updater(store, listOf(server.address))

        val failed = updater.check(CatalogUpdateTrigger.BACKGROUND)
        assertEquals(CatalogUpdateResult.Failed(retryable = true), failed)

        server.signatureResponse = null
        server.deliver(v1())
        clock.nowMillis = 2_000L
        assertEquals(
            CatalogUpdateResult.UpToDate(1),
            updater.check(CatalogUpdateTrigger.ON_DEMAND)
        )

        server.deliver(v2())
        val requests = server.bundleRequests().size
        val retried = updater.check(CatalogUpdateTrigger.BACKGROUND, retry = true)

        assertEquals(CatalogUpdateResult.Skipped, retried)
        assertEquals(requests, server.bundleRequests().size)
        assertEquals(1, store.state.value?.version)
    }

    @Test
    fun `an app update forgets refused bundles and saved validators`() = runTest {
        val store = store(v1())
        store.load()
        val server = server()
        val offered = v2()
        server.deliver(offered, etag = "\"version-2\"")
        val row = checkNotNull(database.catalogStateDao().read())
        val stale = CatalogUpdateBookkeepingCodec.encode(
            CatalogUpdateBookkeeping(
                etags = mapOf(server.address to "\"version-2\""),
                refused = listOf(RefusedCatalogBundle(2, catalogSha256Hex(offered.bytes))),
                engineLevel = 0
            )
        )
        database.catalogStateDao().save(row.copy(etags = stale))
        val updater = updater(store, listOf(server.address))

        val result = updater.check()

        assertEquals(CatalogUpdateResult.Updated(2), result)
        assertEquals(2, store.state.value?.version)
        assertEquals(1, server.bundleRequests().size)
        assertNull(server.bundleRequests().single().headers["If-None-Match"])
    }

    @Test
    fun `automatic checks over simulated days match the configured spacing`() = runTest {
        val store = store(v1())
        store.load()
        val server = server()
        server.deliver(v1(), etag = "\"unchanged\"")
        val updater = updater(store, listOf(server.address))

        var appOpenChecks = 0
        for (hour in 0 until 72) {
            clock.nowMillis = hour * 60 * 60 * 1000L
            if (updater.check(CatalogUpdateTrigger.APP_OPEN) != CatalogUpdateResult.Skipped) {
                appOpenChecks++
            }
        }
        assertEquals(24, appOpenChecks)
        assertEquals(24, server.bundleRequests().size)

        database.close()
        deleteTestDatabase(databaseFile)
        catalogDirectory.deleteRecursively()
        database = openTestDatabase(databaseFile)
        val backgroundStore = store(v1())
        backgroundStore.load()
        val backgroundServer = server()
        backgroundServer.deliver(v1(), etag = "\"background\"")
        clock.nowMillis = 0
        val background = updater(backgroundStore, listOf(backgroundServer.address))

        var backgroundChecks = 0
        for (hour in 0 until 72) {
            clock.nowMillis = hour * 60 * 60 * 1000L
            if (background.check(CatalogUpdateTrigger.BACKGROUND) != CatalogUpdateResult.Skipped) {
                backgroundChecks++
            }
        }
        assertEquals(6, backgroundChecks)
        assertEquals(6, backgroundServer.bundleRequests().size)
    }

    @Test
    fun `recipe failure checks happen at most once every six hours`() = runTest {
        val store = store(v1())
        store.load()
        val server = server()
        server.deliver(v1(), etag = "\"recipe\"")
        val updater = updater(store, listOf(server.address))

        var checks = 0
        for (hour in listOf(0, 1, 5, 6, 7, 12, 13)) {
            clock.nowMillis = hour * 60 * 60 * 1000L
            if (updater.check(CatalogUpdateTrigger.RECIPE_FAILURE) != CatalogUpdateResult.Skipped) {
                checks++
            }
        }

        assertEquals(3, checks)
        assertEquals(3, server.bundleRequests().size)
    }

    @Test
    fun `a retry after a storage failure is not hidden by a saved validator`() = runTest {
        val store = store(v1())
        store.load()
        val server = server()
        server.deliver(v2(), etag = "\"version-2\"")
        val updater = updater(store, listOf(server.address))
        catalogDirectory.mkdirs()
        val blocker = File(catalogDirectory, "bundles")
        blocker.writeText("blocked")

        val failed = updater.check()

        assertEquals(CatalogUpdateResult.Failed(retryable = true), failed)
        val saved = CatalogUpdateBookkeepingCodec.decode(
            database.catalogStateDao().read()?.etags
        )
        assertFalse(saved.etags.containsKey(server.address))
        blocker.delete()

        val retried = updater.check(CatalogUpdateTrigger.BACKGROUND, retry = true)

        assertEquals(CatalogUpdateResult.Updated(2), retried)
        assertEquals(2, store.state.value?.version)
        assertEquals(2, server.bundleRequests().size)
        assertNull(server.bundleRequests()[1].headers["If-None-Match"])
    }

    @Test
    fun `a retry after workmanager backoff bypasses the automatic spacing`() = runTest {
        val store = store(v1())
        store.load()
        val server = server()
        server.deliver(v2())
        server.signatureResponse = { MockResponse.Builder().code(503).build() }
        val updater = updater(store, listOf(server.address))

        val failed = updater.check(CatalogUpdateTrigger.BACKGROUND)
        assertEquals(CatalogUpdateResult.Failed(retryable = true), failed)
        clock.nowMillis += 15 * 60 * 1000L
        assertEquals(
            CatalogUpdateResult.Skipped,
            updater.check(CatalogUpdateTrigger.BACKGROUND)
        )

        server.signatureResponse = null
        val retried = updater.check(CatalogUpdateTrigger.BACKGROUND, retry = true)

        assertEquals(CatalogUpdateResult.Updated(2), retried)
        assertEquals(2, store.state.value?.version)
        assertEquals(2, server.bundleRequests().size)
    }

    /** Waits on the real clock, because the mock server answers on its own threads. */
    private suspend fun awaitBundleRequests(server: AddressServer, count: Int) {
        withContext(Dispatchers.IO) {
            val deadline = System.nanoTime() + 5_000_000_000L
            while (server.bundleRequests().size < count && System.nanoTime() < deadline) {
                Thread.sleep(5)
            }
        }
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
            pipelines = listOf(
                catalogPipeline("ada/en", hashes = catalogHashes(card = "card-2")),
                catalogPipeline("beta/en", hashes = catalogHashes(card = "card-2"))
            )
        )
    )

    private fun v3(): SignedBundle = CatalogSigning.signed(
        catalogBundle(
            3,
            updateUrls = emptyList(),
            pipelines = listOf(
                catalogPipeline("ada/en", hashes = catalogHashes(card = "card-3")),
                catalogPipeline("beta/en", hashes = catalogHashes(card = "card-3"))
            )
        )
    )

    private fun server(): AddressServer = AddressServer().start().also { servers += it }

    private fun store(
        packaged: SignedBundle,
        changes: RecipeChangeApplier = RecipeChangeApplier.None
    ): CatalogStore = CatalogStore(
        database,
        catalogDirectory,
        PackagedBundle { packaged },
        CatalogSigning.reader(),
        recipeChanges = changes,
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
