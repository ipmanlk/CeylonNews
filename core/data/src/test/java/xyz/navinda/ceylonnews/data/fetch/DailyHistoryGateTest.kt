package xyz.navinda.ceylonnews.data.fetch

import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import xyz.navinda.ceylonnews.data.time.Clock
import xyz.navinda.ceylonnews.ingest.engine.FailureKind
import xyz.navinda.ceylonnews.ingest.engine.ListResult
import xyz.navinda.ceylonnews.ingest.net.DailyHistoryStore
import xyz.navinda.ceylonnews.ingest.net.HostScope

class DailyHistoryGateTest {
    /** Counts every request in one place, as the store does for one publisher and source. */
    private class CountingStore : DailyHistoryStore {
        private var used = 0

        override suspend fun count(scope: HostScope, day: LocalDate): Int = used

        override suspend fun record(scope: HostScope, day: LocalDate): Int = ++used
    }

    /** The bundle allows sixty older-story requests a day per source, and the next one is refused. */
    @Test
    fun `the sixtieth older-story request of a day is allowed and the sixty-first is refused`() =
        runBlocking {
            val gate = DailyHistoryGate(CountingStore(), Clock { 1_700_000_000_000L })

            repeat(60) { assertNull(gate.check("ada.example", "ada/en", HISTORY_PER_DAY)) }
            val refused = gate.check("ada.example", "ada/en", HISTORY_PER_DAY) as ListResult.Failed

            assertEquals(FailureKind.RATE_LIMITED, refused.kind)
            assertEquals(HISTORY_LIMIT_DETAIL, refused.detail)
        }

    private companion object {
        const val HISTORY_PER_DAY = 60
    }
}
