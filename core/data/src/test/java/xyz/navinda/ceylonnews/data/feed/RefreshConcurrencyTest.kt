package xyz.navinda.ceylonnews.data.feed

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.ingest.engine.FailureKind
import xyz.navinda.ceylonnews.ingest.engine.ListResult

/** How many pipelines one refresh pass runs at the same time. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
internal class RefreshConcurrencyTest : FeedTestBase() {
    @Test
    fun `a pass asks several publishers at the same time`() = runTest {
        val recipes = (1..5).associate { index ->
            "publisher$index/en" to ownRecipe(covers = listOf("main$index"))
        }
        val catalog = loadCatalogPipelines(recipes)
        val inFlight = AtomicInteger()
        val peak = AtomicInteger()
        val lists = StubLists(
            latestAnswer = {
                val now = inFlight.incrementAndGet()
                peak.accumulateAndGet(now) { left, right -> maxOf(left, right) }
                delay(200)
                inFlight.decrementAndGet()
                pageAnswer(emptyList())
            }
        )

        service(lists, catalog = catalog).refresh(RefreshRequest(force = true))

        assertTrue("peak was ${peak.get()}", peak.get() >= 2)
    }

    @Test
    fun `answered includes pipelines that fail`() = runTest {
        val recipes = (1..5).associate { index ->
            "publisher$index/en" to ownRecipe(covers = listOf("main$index"))
        }
        val catalog = loadCatalogPipelines(recipes)
        val refresh = service(
            StubLists(latestAnswer = {
                ListResult.Failed(FailureKind.NO_ITEMS, detail = "offline")
            }),
            catalog = catalog
        )

        refresh.refresh(RefreshRequest(force = true))

        assertEquals(5, refresh.progress.value.answered)
        assertEquals(RefreshPhase.DONE, refresh.progress.value.phase)
    }
}
