package xyz.navinda.ceylonnews.platform.work

import androidx.work.ListenableWorker.Result
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test
import xyz.navinda.ceylonnews.data.store.CleanupReport

/** Optional background work keeps cancellation and cleanup asks for a retry when held up. */
class BackgroundWorkerGuardsTest {
    @Test
    fun `a stopped job keeps its cancellation`() = runTest {
        try {
            optionalBackgroundWork { throw CancellationException("stopped") }
            fail("the cancellation was swallowed")
        } catch (error: CancellationException) {
            assertEquals("stopped", error.message)
        }
    }

    @Test
    fun `any other failure in optional work is ignored`() = runTest {
        optionalBackgroundWork { throw IllegalStateException("boom") }
    }

    @Test
    fun `cleanup retries when a screen kept it away`() {
        assertEquals(
            Result.retry(),
            cleanupResult(CleanupReport(ran = false, stoppedWhileOpen = true))
        )
    }

    @Test
    fun `cleanup retries when it stopped part way through`() {
        assertEquals(
            Result.retry(),
            cleanupResult(CleanupReport(ran = true, stoppedWhileOpen = true))
        )
    }

    @Test
    fun `cleanup succeeds after a full pass`() {
        assertEquals(Result.success(), cleanupResult(CleanupReport()))
    }
}
