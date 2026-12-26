package xyz.navinda.ceylonnews.data.feed

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.Duration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.catalog.CatalogInstall
import xyz.navinda.ceylonnews.data.catalog.CatalogSigning
import xyz.navinda.ceylonnews.data.catalog.catalogBundle
import xyz.navinda.ceylonnews.data.catalog.catalogPipeline
import xyz.navinda.ceylonnews.ingest.engine.FailureKind
import xyz.navinda.ceylonnews.ingest.engine.ListResult

/**
 * One pipeline's unexpected exception is recorded as that pipeline's failure and never
 * cancels the neighbours. Cancellation is different: it stops the whole pass.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
internal class RefreshPassIsolationTest : FeedTestBase() {
    @Test
    fun `a failing pipeline beside a healthy one records its failure and saves the healthy`() =
        runTest {
            val catalog = loadCatalogPipelines(
                mapOf(
                    "good/en" to ownRecipe(covers = listOf("main")),
                    "bad/en" to ownRecipe(covers = listOf("main"))
                )
            )
            val lists = StubLists(
                latestAnswer = { call ->
                    if (call.sourceId == "bad") error("the disk is full")
                    pageAnswer(listOf(storyItem("https://ada.example/healthy")))
                }
            )

            val report = service(lists, catalog = catalog).refresh(RefreshRequest(force = true))

            assertEquals(1, report.stories)
            assertEquals(listOf("bad/en"), report.failures)
            assertTrue(database.storedStories("good/en").isNotEmpty())
            assertTrue(database.storedStories("bad/en").isEmpty())
            val row = checkNotNull(database.pipelineDao().byId("bad/en"))
            assertEquals("other", row.failureKind)
            assertEquals(1, row.failures)
            assertEquals(
                TEST_NOW.toEpochMilli() + 15 * 60_000L,
                row.nextDueAt
            )
            assertNotNull(database.pipelineDao().byId("good/en")?.lastOkAt)
        }

    @Test
    fun `an unexpected failure retries after the growing backoff and can run again`() = runTest {
        val catalog = loadCatalog(ownRecipe(covers = listOf("main")))
        val lists = StubLists(
            latestAnswer = { call ->
                if (call.attempt == 0) error("the disk is full")
                pageAnswer(listOf(storyItem("https://ada.example/after")))
            }
        )

        val first = service(lists, catalog = catalog).refresh(RefreshRequest(force = true))
        assertEquals(listOf(TEST_PIPELINE), first.failures)

        clock.advance(15)
        val second = service(lists, catalog = catalog).refresh(RefreshRequest())

        assertEquals(1, second.stories)
        assertNotNull(database.storedStories()["https://ada.example/after"])
        val row = checkNotNull(database.pipelineDao().byId(TEST_PIPELINE))
        assertEquals(0, row.failures)
        assertNull(row.failureKind)
    }

    @Test
    fun `cancellation passes through instead of being recorded as a pipeline failure`() = runTest {
        val catalog = loadCatalog(ownRecipe(covers = listOf("main")))
        val lists = StubLists(
            latestAnswer = { throw CancellationException("a reset cancelled the pass") }
        )
        var cancelled = false

        try {
            service(lists, catalog = catalog).refresh(RefreshRequest(force = true))
        } catch (expected: CancellationException) {
            cancelled = true
        }

        assertTrue(cancelled)
        assertNull(database.pipelineDao().byId(TEST_PIPELINE)?.failureKind)
    }

    @Test
    fun `a browser-only pipeline waits for the app instead of failing`() = runTest {
        val catalog = loadCatalog(ownRecipe(covers = listOf("main")))
        val lists = StubLists(
            latestAnswer = {
                ListResult.Failed(FailureKind.NEEDS_FOREGROUND, detail = "browser_foreground")
            }
        )

        val report = service(lists, catalog = catalog).refresh(RefreshRequest(force = true))

        assertEquals(0, report.failures.size)
        assertEquals("ada", lists.latestCalls.single().sourceId)
        assertEquals(null, database.pipelineDao().byId(TEST_PIPELINE)?.failureKind)
        assertEquals(
            TEST_NOW.toEpochMilli() + 30 * 60_000L,
            database.pipelineDao().byId(TEST_PIPELINE)?.nextDueAt
        )
    }

    @Test
    fun `a source added after the first refresh announces nothing`() = runTest {
        val recipe = ownRecipe(covers = listOf("main"))
        val catalog = loadCatalog(recipe)
        val lists = StubLists(
            latestAnswer = { pageAnswer(listOf(storyItem("https://ada.example/first"))) }
        )
        service(lists, catalog = catalog).refresh(RefreshRequest())
        assertTrue(database.storedStories().values.none { it.announce })

        val added = catalogBundle(
            2,
            listOf(
                catalogPipeline(id = TEST_PIPELINE, recipe = recipe),
                catalogPipeline(id = "added/en", recipe = recipe)
            )
        )
        assertTrue(catalog.install(CatalogSigning.signed(added)) is CatalogInstall.Activated)
        clock.advance(31)
        val addedLists = StubLists(
            latestAnswer = { call ->
                if (call.sourceId == "added") {
                    pageAnswer(
                        listOf(
                            storyItem(
                                "https://ada.example/added",
                                at = clock.instant().minusSeconds(60)
                            )
                        )
                    )
                } else {
                    pageAnswer(
                        listOf(
                            storyItem(
                                "https://ada.example/second",
                                at = clock.instant().minusSeconds(120)
                            )
                        )
                    )
                }
            }
        )
        val report = service(addedLists, catalog = catalog).refresh(RefreshRequest(force = true))

        assertEquals(1, report.announced)
        assertTrue(database.storedStories("added/en").values.none { it.announce })
        assertTrue(checkNotNull(database.storedStories()["https://ada.example/second"]).announce)
    }

    @Test
    fun `a first refresh of a pipeline saving an older story still announces nothing`() = runTest {
        val catalog = loadCatalog(ownRecipe(covers = listOf("main")))
        val lists = StubLists(
            latestAnswer = {
                pageAnswer(
                    listOf(
                        storyItem(
                            "https://ada.example/older",
                            at = TEST_NOW.minus(Duration.ofHours(20))
                        )
                    )
                )
            }
        )

        val report = service(lists, catalog = catalog).refresh(RefreshRequest(force = true))

        assertEquals(0, report.announced)
        assertFalse(checkNotNull(database.storedStories()["https://ada.example/older"]).announce)
    }
}
