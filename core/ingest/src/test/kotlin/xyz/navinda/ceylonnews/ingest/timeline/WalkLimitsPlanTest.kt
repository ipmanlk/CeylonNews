package xyz.navinda.ceylonnews.ingest.timeline

import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** The older-stories budget values of the plan, and the join limit at its boundary. */
@OptIn(ExperimentalCoroutinesApi::class)
class WalkLimitsPlanTest {
    private val base = Instant.parse("2026-12-26T12:00:00Z")

    @Test
    fun `the load-older defaults are the plan's values`() {
        val limits = WalkLimits()

        assertEquals(30, limits.want)
        assertEquals(6, limits.rounds)
        assertEquals(12, limits.requests)
        assertEquals(24, limits.joinRequests)
        assertEquals(Duration.ofSeconds(20), limits.total)
        assertEquals(Duration.ofSeconds(8), limits.perRequest)
        assertEquals(Duration.ofHours(6), limits.outOfDateAfter)
    }

    @Test
    fun `joining stops at exactly its own limit of twenty four requests`() = runTest {
        val clock = TestClock(testScheduler, base)
        val store = FakeStore()
        val pages = FakePages(clock)
        val sources = (0 until 30).map { index ->
            val id = "s$index"
            pages.put(
                id,
                "main",
                publisher(HistoryPager.Time(), pageSize = 5).apply {
                    add(FakeStory("$id-0", base.minus(Duration.ofHours(1))))
                }
            )
            source(
                id = id,
                host = "host-$index",
                lastOkAt = base,
                coverage = ListCoverage("main"),
                rules = timeRules()
            )
        }
        val aside = sources.associate { it.id to AsideReason.NOT_COVERED }
        val request = WalkRequest(SessionView(0, emptySet(), Instant.MIN, base, aside), sources)

        val outcome = LoadOlderWalker(pages, store, store, clock, WalkLimits(want = 0))
            .loadOlder(request)

        assertEquals(24, outcome.joinRequests)
    }
}
