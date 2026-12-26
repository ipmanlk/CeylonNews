package xyz.navinda.ceylonnews.ingest.timeline

import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** One walk is shared by two screens, and leaving does not take it away from the other. */
@OptIn(ExperimentalCoroutinesApi::class)
class WalkHubTest {
    private val base = Instant.parse("2026-12-26T12:00:00Z")

    private fun hoursAgo(hours: Long): Instant = base.minus(Duration.ofHours(hours))

    private fun limits(
        want: Int = 3,
        rounds: Int = 4,
        requests: Int = 8
    ): WalkLimits = WalkLimits(
        want = want,
        rounds = rounds,
        requests = requests,
        joinRequests = 24,
        parallel = 4,
        total = Duration.ofSeconds(20),
        perRequest = Duration.ofSeconds(8),
        catchUpRounds = 8,
        outOfDateAfter = Duration.ofHours(6),
        targetWindow = Duration.ofHours(24)
    )

    private fun feedPublisher(prefix: String, count: Int, pageSize: Int = 5): FakePublisher =
        publisher(HistoryPager.Time(), pageSize).also { fake ->
            repeat(count) { index ->
                fake.add(FakeStory("$prefix-${index + 21}", hoursAgo(21L + index)))
            }
        }

    private fun source(): WalkSource = source(
        id = "a",
        name = "Alpha",
        lastOkAt = base.minus(Duration.ofMinutes(5)),
        coverage = covered(
            newestAt = base.minus(Duration.ofMinutes(5)),
            oldestAt = hoursAgo(20)
        ),
        rules = timeRules()
    )

    private fun view(): SessionView = SessionView(
        snapshotRow = 0,
        held = emptySet(),
        horizon = hoursAgo(20),
        readBefore = base,
        aside = emptyMap()
    )

    @Test
    fun `case 36 two screens asking for the same feed share one walk`() = runTest {
        val clock = TestClock(testScheduler, base)
        val store = FakeStore()
        val pages = FakePages(clock).apply { put("a", "main", feedPublisher("a", 30)) }
        val walker = LoadOlderWalker(pages, store, store, clock, limits(want = 10, rounds = 3))
        val hub = WalkHub(backgroundScope, walker)
        val request = WalkRequest(view(), listOf(source()), key = "feed")

        val outcomes = awaitAll(
            async { hub.load(request) },
            async { hub.load(request) }
        )

        assertEquals(outcomes[0], outcomes[1])
        assertEquals(outcomes[0].requests + outcomes[0].joinRequests, pages.requests())
    }

    @Test
    fun `cancelling one waiter keeps the walk for the other`() = runTest {
        val clock = TestClock(testScheduler, base)
        val store = FakeStore()
        val pages = FakePages(clock).apply { put("a", "main", feedPublisher("a", 30)) }
        val secondStarted = CompletableDeferred<Unit>()
        pages.pause = { _, number ->
            if (number == 2) {
                secondStarted.complete(Unit)
                5_000L
            } else {
                0L
            }
        }
        val walker = LoadOlderWalker(pages, store, store, clock, limits(want = 1000, rounds = 2))
        val hub = WalkHub(backgroundScope, walker)
        val request = WalkRequest(view(), listOf(source()), key = "feed")

        val first = async { hub.load(request) }
        secondStarted.await()
        val second = async { hub.load(request) }
        first.cancelAndJoin()

        val outcome = second.await()
        assertFalse(outcome.sources.isEmpty())
        assertEquals(2, outcome.requests)
        assertEquals(2, pages.requests())
        assertEquals(2, store.saves.size)
    }

    @Test
    fun `finished pages are kept when the only caller cancels`() = runTest {
        val clock = TestClock(testScheduler, base)
        val store = FakeStore()
        val pages = FakePages(clock).apply { put("a", "main", feedPublisher("a", 30)) }
        val firstSaved = CompletableDeferred<Unit>()
        store.onSave = {
            if (store.saves.size == 1) firstSaved.complete(Unit)
        }
        pages.pause = { _, number -> if (number == 2) 100_000L else 0L }
        val walker = LoadOlderWalker(pages, store, store, clock, limits(want = 1000, rounds = 4))
        val hub = WalkHub(backgroundScope, walker)
        val request = WalkRequest(view(), listOf(source()), key = "feed")

        val caller = async { hub.load(request) }
        firstSaved.await()
        caller.cancelAndJoin()

        assertTrue(store.saves.isNotEmpty())
        assertTrue(store.coverages.isNotEmpty())
        assertEquals(1, pages.requests())
    }
}
