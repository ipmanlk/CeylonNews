package xyz.navinda.ceylonnews.data.fetch

import java.time.Instant
import xyz.navinda.ceylonnews.data.time.Clock
import xyz.navinda.ceylonnews.ingest.engine.FailureKind
import xyz.navinda.ceylonnews.ingest.engine.ListResult
import xyz.navinda.ceylonnews.ingest.net.DailyHistoryStore
import xyz.navinda.ceylonnews.ingest.net.HostScope

/** The detail a refused history request carries, so the walk can show its daily limit. */
const val HISTORY_LIMIT_DETAIL = "daily_limit"

/**
 * Counts one older-story request per publisher and source, and refuses it once the
 * bundle's daily allowance is used up. A limit of zero or less turns history off.
 */
class DailyHistoryGate(private val store: DailyHistoryStore, private val clock: Clock) {
    /** Records the request when it fits, or returns the refusal the caller should use. */
    suspend fun check(host: String, sourceId: String, limit: Int): ListResult? {
        val refusal = ListResult.Failed(FailureKind.RATE_LIMITED, detail = HISTORY_LIMIT_DETAIL)
        if (limit <= 0) return refusal
        val day = historyDay(Instant.ofEpochMilli(clock.nowMillis()))
        val used = store.record(HostScope.of(host, sourceId), day)
        return if (used <= limit) null else refusal
    }
}
