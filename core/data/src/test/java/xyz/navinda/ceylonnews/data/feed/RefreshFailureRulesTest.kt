package xyz.navinda.ceylonnews.data.feed

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.ingest.engine.FailureKind
import xyz.navinda.ceylonnews.ingest.engine.ListResult

/** What a failed newest answer does to the pipeline's health and due time. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
internal class RefreshFailureRulesTest : FeedTestBase() {
    private suspend fun catalog() = loadCatalog(ownRecipe(covers = listOf("main")))

    @Test
    fun `a network failure counts as a pipeline failure and backs off`() = runTest {
        val lists = StubLists(latestAnswer = { ListResult.Failed(FailureKind.NETWORK) })

        val report = service(lists, catalog = catalog()).refresh(RefreshRequest(force = true))

        assertEquals(listOf(TEST_PIPELINE), report.failures)
        val row = checkNotNull(database.pipelineDao().byId(TEST_PIPELINE))
        assertEquals(1, row.failures)
        assertEquals("network", row.failureKind)
        assertEquals(TEST_NOW.toEpochMilli() + 15 * 60_000L, checkNotNull(row.nextDueAt))
    }

    @Test
    fun `an offline answer leaves the due time the pipeline already had`() = runTest {
        val catalog = catalog()
        service(
            StubLists(latestAnswer = { pageAnswer(emptyList()) }),
            catalog = catalog
        ).refresh(RefreshRequest(force = true))
        val due = TEST_NOW.toEpochMilli() + 3600_000L
        database.pipelineDao().scheduleNext(TEST_PIPELINE, due)
        val lists = StubLists(latestAnswer = { ListResult.Failed(FailureKind.OFFLINE) })

        val report = service(lists, catalog = catalog).refresh(RefreshRequest(force = true))

        assertEquals(1, report.skipped)
        assertTrue(report.failures.isEmpty())
        val row = checkNotNull(database.pipelineDao().byId(TEST_PIPELINE))
        assertEquals(0, row.failures)
        assertEquals(due, checkNotNull(row.nextDueAt))
    }

    @Test
    fun `an oversized answer outside the run budget counts and backs off`() = runTest {
        val lists = StubLists(
            latestAnswer = {
                ListResult.Failed(FailureKind.TOO_LARGE, detail = "response_size")
            }
        )

        val report = service(lists, catalog = catalog()).refresh(RefreshRequest(force = true))

        assertEquals(listOf(TEST_PIPELINE), report.failures)
        val row = checkNotNull(database.pipelineDao().byId(TEST_PIPELINE))
        assertEquals(1, row.failures)
        assertEquals(TEST_NOW.toEpochMilli() + 15 * 60_000L, checkNotNull(row.nextDueAt))
    }
}
