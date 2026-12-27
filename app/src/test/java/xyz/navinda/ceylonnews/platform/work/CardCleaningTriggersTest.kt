package xyz.navinda.ceylonnews.platform.work

import androidx.work.ListenableWorker.Result
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.data.catalog.CatalogUpdateResult
import xyz.navinda.ceylonnews.data.store.CleanupReport

/**
 * The background passes that finish cleaning stored cards after a recipe change. Each
 * batch runs after its storage or catalog step, and a finished pass never waits on it.
 */
class CardCleaningTriggersTest {
    @Test
    fun `a finished cleanup pass cleans one batch of cards`() = runBlocking {
        val log = mutableListOf<String>()
        val report = cleanupPass(
            run = {
                log += "cleanup"
                CleanupReport()
            },
            cleanCards = {
                log += "cards"
                200
            }
        )

        assertEquals(listOf("cleanup", "cards"), log)
        assertEquals(Result.success(), cleanupResult(report))
    }

    @Test
    fun `a cleanup pass held back by an open screen leaves cards for later`() = runBlocking {
        for (held in listOf(
            CleanupReport(ran = false, stoppedWhileOpen = true),
            CleanupReport(ran = true, stoppedWhileOpen = true)
        )) {
            var cleaned = false
            val report = cleanupPass(
                run = { held },
                cleanCards = {
                    cleaned = true
                    0
                }
            )

            assertEquals(held, report)
            assertTrue("cards were cleaned while a screen was open", !cleaned)
        }
    }

    @Test
    fun `a failing card batch does not turn a finished cleanup into a retry`() = runBlocking {
        val report = cleanupPass(
            run = { CleanupReport() },
            cleanCards = { throw IllegalStateException("database busy") }
        )

        assertEquals(Result.success(), cleanupResult(report))
    }

    @Test
    fun `a catalog check cleans cards after the check finishes`() = runBlocking {
        val log = mutableListOf<String>()
        val result = catalogCheckResult(
            check = {
                log += "check"
                CatalogUpdateResult.Updated(3)
            },
            cleanCards = {
                log += "cards"
                12
            }
        )

        assertEquals(listOf("check", "cards"), log)
        assertEquals(Result.success(), result)
    }

    @Test
    fun `a catalog check that failed still cleans cards and keeps its retry`() = runBlocking {
        var cleaned = false
        val result = catalogCheckResult(
            check = { CatalogUpdateResult.Failed(retryable = true) },
            cleanCards = {
                cleaned = true
                0
            }
        )

        assertTrue(cleaned)
        assertEquals(Result.retry(), result)
    }

    @Test
    fun `a failing card batch after a catalog check keeps the check's result`() = runBlocking {
        val result = catalogCheckResult(
            check = { CatalogUpdateResult.UpToDate(3) },
            cleanCards = { throw IllegalStateException("database busy") }
        )

        assertEquals(Result.success(), result)
    }
}
