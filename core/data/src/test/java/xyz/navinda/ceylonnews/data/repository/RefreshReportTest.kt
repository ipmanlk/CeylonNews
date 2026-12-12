package xyz.navinda.ceylonnews.data.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A pass with publisher failures must not read as an empty successful refresh. */
class RefreshReportTest {
    @Test
    fun `a pass where every attempted source failed is a complete failure`() {
        val report = report(visited = 2, skipped = 0, failures = listOf("a", "b"))

        assertTrue(report.completeFailure)
        assertEquals("a; b", report.failureSummary)
    }

    @Test
    fun `skipped sources do not turn a quiet pass into a failure`() {
        val report = report(visited = 2, skipped = 2, failures = emptyList())

        assertEquals(0, report.attempted)
        assertFalse(report.completeFailure)
        assertNull(report.failureSummary)
    }

    @Test
    fun `a successful publisher keeps a partial failure a success`() {
        val report = report(visited = 2, skipped = 0, failures = listOf("a"))

        assertEquals(2, report.attempted)
        assertFalse(report.completeFailure)
        assertEquals("a", report.failureSummary)
    }

    @Test
    fun `a pass with no discovered stories is still a success`() {
        val report = report(visited = 1, skipped = 0, failures = emptyList())

        assertFalse(report.completeFailure)
        assertEquals(0, report.discovered)
    }

    private fun report(
        visited: Int,
        skipped: Int,
        failures: List<String>
    ) = RefreshReport(
        sourcesVisited = visited,
        sourcesSkipped = skipped,
        discovered = 0,
        summariesStored = 0,
        bodiesStored = 0,
        rejected = 0,
        failures = failures
    )
}
