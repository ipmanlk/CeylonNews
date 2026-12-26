package xyz.navinda.ceylonnews.ingest.timeline

import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.engine.FailureKind
import xyz.navinda.ceylonnews.ingest.engine.ListResult

/** The time, budget, sharing and limit rules the walker follows on top of the loop. */
@OptIn(ExperimentalCoroutinesApi::class)
class WalkPoliciesTest {
    private val base = Instant.parse("2026-12-26T12:00:00Z")

    private fun hoursAgo(hours: Long): Instant = base.minus(Duration.ofHours(hours))

    private fun limits(
        want: Int = 5,
        rounds: Int = 2,
        requests: Int = 12,
        joinRequests: Int = 24,
        parallel: Int = 4,
        catchUpRounds: Int = 6
    ): WalkLimits = WalkLimits(
        want = want,
        rounds = rounds,
        requests = requests,
        joinRequests = joinRequests,
        parallel = parallel,
        catchUpRounds = catchUpRounds,
        outOfDateAfter = Duration.ofHours(6),
        targetWindow = Duration.ofHours(12)
    )

    private fun view(
        horizon: Instant,
        aside: Map<String, AsideReason> = emptyMap()
    ): SessionView = SessionView(0, emptySet(), horizon, base, aside)

    private fun emptyCoverage(listId: String = "main"): ListCoverage =
        ListCoverage(listId, emptyList())

    @Test
    fun `a newest page is judged by the time before its request`() = runTest {
        val clock = TestClock(testScheduler, base)
        val store = FakeStore()
        val pages = FakePages(clock).apply { hang = { 3_000 } }

        val joined = publisher(HistoryPager.Time(), pageSize = 5).also {
            it.add(FakeStory("a-new", base.plusSeconds(5)))
            it.add(FakeStory("a-old", hoursAgo(1)))
        }
        pages.put("a", "main", joined)
        val a = source(
            "a",
            lastOkAt = base,
            coverage = emptyCoverage(),
            rules = timeRules()
        )

        val unchanged = publisher(HistoryPager.Time(), pageSize = 5).apply {
            respond = { ListResult.NotModified }
        }
        pages.put("b", "main", unchanged)
        val b = source(
            "b",
            lastOkAt = base,
            coverage = covered(newestAt = hoursAgo(10), oldestAt = hoursAgo(30)),
            rules = timeRules()
        )

        walk(
            pages,
            store,
            clock,
            WalkRequest(
                session = view(
                    hoursAgo(40),
                    aside = mapOf(
                        "a" to AsideReason.NOT_COVERED,
                        "b" to AsideReason.NOT_COVERED
                    )
                ),
                sources = listOf(a, b),
                screen = FeedScreen.SOURCE
            ),
            limits(want = 1, rounds = 1, catchUpRounds = 0)
        )

        assertEquals(base, store.coverages["a" to "main"]!!.top!!.newestAt)
        assertEquals(base, store.coverages["b" to "main"]!!.top!!.newestAt)
    }

    @Test
    fun `an out-of-date source records its newest page before it rejoins`() = runTest {
        val clock = TestClock(testScheduler, base)
        val store = FakeStore()
        val pages = FakePages(clock)

        val gap = publisher(HistoryPager.Time(), pageSize = 10)
        gap.add(FakeStory("a-new", base.minus(Duration.ofHours(2))))
        var hours = 3L
        repeat(18) {
            gap.add(FakeStory("a-gap-$it", base.minus(Duration.ofHours(hours))))
            hours++
        }
        hours = 72
        repeat(6) {
            gap.add(FakeStory("a-old-$it", base.minus(Duration.ofHours(hours))))
            hours += 6
        }
        pages.put("a", "main", gap)
        val a = source(
            "a",
            lastOkAt = base.minus(Duration.ofDays(3)),
            coverage = covered(
                newestAt = base.minus(Duration.ofDays(3)),
                oldestAt = base.minus(Duration.ofDays(4))
            ),
            rules = timeRules(pageSize = 10)
        )
        store.coverages["a" to "main"] = a.lists.first().coverage

        val fine = publisher(HistoryPager.Time(), pageSize = 10).also { fake ->
            repeat(20) { index ->
                fake.add(FakeStory("b-$index", base.minus(Duration.ofHours(index.toLong()))))
            }
        }
        pages.put("b", "main", fine)
        val b = source(
            "b",
            lastOkAt = base,
            coverage = covered(newestAt = base, oldestAt = hoursAgo(20)),
            rules = timeRules(pageSize = 10)
        )
        store.coverages["b" to "main"] = b.lists.first().coverage
        for (story in fine.stories) {
            if (story.at.isAfter(hoursAgo(20))) store.add("b", story.key, story.at)
        }

        val walkLimits = limits(want = 5, rounds = 3, catchUpRounds = 4)
        val walker = LoadOlderWalker(pages, store, store, clock, walkLimits)
        val session = FeedSession.start(
            listOf(a, b),
            FeedScreen.HOME,
            store,
            clock,
            limits = walkLimits
        )
        assertEquals(AsideReason.OUT_OF_DATE, session.view.aside["a"])

        val outcome = session.loadOlder(walker, store)

        assertNull(outcome.session.view.aside["a"])
        assertTrue(store.contains("a-new"))
        val horizon = outcome.session.view.horizon
        val listed = gap.stories.filter { it.at.isAfter(horizon) }
        assertTrue(listed.all { store.contains(it.key) })
    }

    @Test
    fun `a session with no source to walk opens below its thirtieth story`() = runTest {
        val clock = TestClock(testScheduler, base)
        val store = FakeStore()
        repeat(40) { index ->
            store.add("a", "a-$index", hoursAgo(index.toLong() + 1))
        }
        val a = source(
            "a",
            lastOkAt = base,
            coverage = emptyCoverage(),
            rules = timeRules()
        )

        val session = FeedSession.start(
            listOf(a),
            FeedScreen.SOURCE,
            store,
            clock,
            limits = limits(want = 30)
        )

        val ordered = store.stories(setOf("a"))
            .sortedWith(
                compareByDescending<StoredStory> { it.sortAt }.thenByDescending { it.rowId }
            )
        assertEquals(ordered[29].sortAt.minusNanos(1), session.view.horizon)
        assertEquals(30, session.visible(store).size)
    }

    @Test
    fun `a short search budget keeps the source active at the request limit`() = runTest {
        val clock = TestClock(testScheduler, base)
        val store = FakeStore()
        val fake = publisher(HistoryPager.Pages(), pageSize = 5).apply {
            respond = { cursor ->
                ListResult.Page(
                    items = itemsOf(FakeStory("a-0", base.minus(Duration.ofMinutes(30)))),
                    next = Cursor.Page(2, usedAt = base),
                    end = null,
                    validators = null,
                    answerNow = base
                )
            }
        }
        val pages = FakePages(clock).apply { put("a", "main", fake) }
        val a = source(
            "a",
            lastOkAt = base,
            coverage = covered(newestAt = base, oldestAt = hoursAgo(1)),
            rules = pageRules(pageSize = 5)
        )
        store.coverages["a" to "main"] = a.lists.first().coverage

        val outcome = walk(
            pages,
            store,
            clock,
            WalkRequest(
                session = view(hoursAgo(1)),
                sources = listOf(a)
            ),
            limits(want = 5, requests = 1, rounds = 3)
        )

        assertEquals(WalkStop.REQUEST_LIMIT, outcome.stop)
        assertTrue(outcome.aside.isEmpty())
        assertEquals(1, outcome.requests)
        assertTrue(store.contains("a-0"))
    }

    @Test
    fun `a step reads the coverage the database holds, not a stale copy`() = runTest {
        val clock = TestClock(testScheduler, base)
        val store = FakeStore()
        val fake = publisher(HistoryPager.Time(), pageSize = 5).also { publisher ->
            repeat(40) { index ->
                publisher.add(
                    FakeStory("a-$index", base.minus(Duration.ofHours(index.toLong())))
                )
            }
        }
        val pages = FakePages(clock).apply { put("a", "main", fake) }
        val database = covered(newestAt = base, oldestAt = hoursAgo(5))
        store.coverages["a" to "main"] = database
        val stale = covered(newestAt = base, oldestAt = hoursAgo(40))
        val a = source("a", lastOkAt = base, coverage = stale, rules = timeRules())

        val outcome = walkerOutcome(
            pages,
            store,
            clock,
            WalkRequest(session = view(hoursAgo(40)), sources = listOf(a)),
            limits(want = 5, rounds = 1)
        )

        assertEquals(database, store.saves.first().from)
        assertTrue(
            store.saves.first().coverage.top!!.oldestAt.isBefore(hoursAgo(5))
        )
        assertTrue(outcome.requests <= 12)
    }

    @Test
    fun `a save that finds a newer coverage keeps the items and takes it over`() = runTest {
        val clock = TestClock(testScheduler, base)
        val store = FakeStore()
        val fake = publisher(HistoryPager.Time(), pageSize = 5).also { publisher ->
            repeat(30) { index ->
                publisher.add(
                    FakeStory("a-$index", base.minus(Duration.ofHours(index.toLong())))
                )
            }
        }
        val pages = FakePages(clock).apply { put("a", "main", fake) }
        val a = source(
            "a",
            lastOkAt = base,
            coverage = covered(newestAt = base, oldestAt = hoursAgo(6)),
            rules = timeRules()
        )
        store.coverages["a" to "main"] = a.lists.first().coverage
        val newer = covered(newestAt = base, oldestAt = hoursAgo(12))
        store.onChange = { _, _, _ -> newer }

        val outcome = walkerOutcome(
            pages,
            store,
            clock,
            WalkRequest(session = view(hoursAgo(6)), sources = listOf(a)),
            limits(want = 5, rounds = 1)
        )

        assertTrue(store.contains("a-6"))
        assertEquals(newer, store.coverages["a" to "main"])
        assertEquals(newer, outcome.sources.first().lists.first().coverage)
    }

    @Test
    fun `two walks over one pipeline take turns and read it fresh`() = runTest {
        val clock = TestClock(testScheduler, base)
        val store = FakeStore()
        val fake = publisher(HistoryPager.Time(), pageSize = 5).also { publisher ->
            repeat(50) { index ->
                publisher.add(
                    FakeStory("a-$index", base.minus(Duration.ofHours(index.toLong())))
                )
            }
        }
        val pages = FakePages(clock).apply {
            put("a", "main", fake)
            pause = { _, _ -> 20 }
        }
        val seed = covered(newestAt = base, oldestAt = hoursAgo(8))
        store.coverages["a" to "main"] = seed
        val a = source("a", lastOkAt = base, coverage = seed, rules = timeRules())
        val walkLimits = limits(want = 5, rounds = 2, requests = 3, parallel = 2)
        val walker = LoadOlderWalker(pages, store, store, clock, walkLimits)
        val first = FeedSession.start(listOf(a), FeedScreen.SOURCE, store, clock)
        val second = FeedSession.start(listOf(a), FeedScreen.SOURCE, store, clock)

        withContext(Dispatchers.Default) {
            coroutineScope {
                listOf(
                    async { first.loadOlder(walker, store) },
                    async { second.loadOlder(walker, store) }
                ).awaitAll()
            }
        }

        assertFalse(store.saves.any { it.changed })
        var expected = seed
        for (save in store.saves.filter { it.pipelineId == "a" }) {
            assertEquals(expected, save.from)
            expected = save.coverage
        }
    }

    @Test
    fun `parallel steps keep their aside marks`() = runTest {
        repeat(10) {
            val clock = TestClock(testScheduler, base)
            val store = FakeStore()
            val pages = FakePages(clock)
            val sources = (0 until 6).map { index ->
                val id = "p$index"
                pages.put(id, "main", publisher(HistoryPager.Time(), pageSize = 5))
                source(
                    id,
                    lastOkAt = base,
                    coverage = covered(newestAt = base, oldestAt = hoursAgo(10)),
                    rules = timeRules()
                )
            }
            pages.up = { false }
            val walker = LoadOlderWalker(
                pages,
                store,
                store,
                clock,
                limits(want = 5, requests = 8, parallel = 4)
            )
            val request = WalkRequest(
                session = view(hoursAgo(10)),
                sources = sources
            )

            val outcome = withContext(Dispatchers.Default) { walker.loadOlder(request) }

            assertEquals(sources.map { it.id }.toSet(), outcome.aside.keys)
            assertTrue(outcome.aside.values.all { it == AsideReason.FAILED })
        }
    }

    @Test
    fun `a rate limit is a daily limit only when it asks to come back tomorrow`() = runTest {
        val clock = TestClock(testScheduler, base)
        val store = FakeStore()
        val pages = FakePages(clock)
        val daily = publisher(HistoryPager.Time(), pageSize = 5).apply {
            respond = { ListResult.Failed(FailureKind.RATE_LIMITED, detail = "daily_limit") }
        }
        val paused = publisher(HistoryPager.Time(), pageSize = 5).apply {
            respond = {
                ListResult.Failed(
                    FailureKind.RATE_LIMITED,
                    retryAt = base.plus(Duration.ofMinutes(2)),
                    detail = "status_429"
                )
            }
        }
        pages.put("a", "main", daily)
        pages.put("b", "main", paused)
        val a = source(
            "a",
            name = "Daily",
            lastOkAt = base,
            coverage = covered(newestAt = base, oldestAt = hoursAgo(10)),
            rules = timeRules()
        )
        val b = source(
            "b",
            name = "Paused",
            lastOkAt = base,
            coverage = covered(newestAt = base, oldestAt = hoursAgo(10)),
            rules = timeRules()
        )

        val outcome = walk(
            pages,
            store,
            clock,
            WalkRequest(session = view(hoursAgo(10)), sources = listOf(a, b))
        )

        assertEquals(AsideReason.DAILY_LIMIT, outcome.aside["a"])
        assertEquals(AsideReason.FAILED, outcome.aside["b"])
        val setAside = outcome.footer as FooterState.SomeSetAside
        assertEquals(listOf("Daily", "Paused").toSet(), setAside.sources.toSet())
    }

    private suspend fun walk(
        pages: FakePages,
        store: FakeStore,
        clock: TestClock,
        request: WalkRequest,
        limits: WalkLimits = limits()
    ): WalkOutcome = walkerOutcome(pages, store, clock, request, limits)

    private suspend fun walkerOutcome(
        pages: FakePages,
        store: FakeStore,
        clock: TestClock,
        request: WalkRequest,
        limits: WalkLimits = limits()
    ): WalkOutcome =
        LoadOlderWalker(pages, store, store, clock, limits).loadOlder(request)
}
