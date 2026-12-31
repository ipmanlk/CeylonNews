package xyz.navinda.ceylonnews.ingest.timeline

import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.engine.FailureKind
import xyz.navinda.ceylonnews.ingest.engine.ListResult

/** The load-older loop, its limits and the footer each ending produces. */
@OptIn(ExperimentalCoroutinesApi::class)
class LoadOlderWalkerTest {
    private val base = Instant.parse("2026-12-26T12:00:00Z")

    private fun hoursAgo(hours: Long): Instant = base.minus(Duration.ofHours(hours))

    private fun limits(
        want: Int = 30,
        rounds: Int = 6,
        requests: Int = 12,
        joinRequests: Int = 24,
        parallel: Int = 4,
        totalSeconds: Long = 20,
        perRequestSeconds: Long = 8,
        catchUpRounds: Int = 8,
        outOfDateHours: Long = 6,
        targetWindowHours: Long = 24
    ): WalkLimits = WalkLimits(
        want = want,
        rounds = rounds,
        requests = requests,
        joinRequests = joinRequests,
        parallel = parallel,
        total = Duration.ofSeconds(totalSeconds),
        perRequest = Duration.ofSeconds(perRequestSeconds),
        catchUpRounds = catchUpRounds,
        outOfDateAfter = Duration.ofHours(outOfDateHours),
        targetWindow = Duration.ofHours(targetWindowHours)
    )

    private fun view(
        horizon: Instant,
        aside: Map<String, AsideReason> = emptyMap(),
        held: Set<Long> = emptySet(),
        snapshot: Long = 0,
        readBefore: Instant = base
    ): SessionView = SessionView(snapshot, held, horizon, readBefore, aside)

    /** A time-list publisher whose stories sit [firstHoursAgo] old and go older by the hour. */
    private fun stories(
        prefix: String,
        firstHoursAgo: Long,
        count: Int,
        stepHours: Long = 1,
        pageSize: Int = 5
    ): FakePublisher = publisher(HistoryPager.Time(), pageSize).also { fake ->
        repeat(count) { index ->
            val at = base.minus(Duration.ofHours(firstHoursAgo + index * stepHours))
            fake.add(FakeStory("$prefix-$index", at))
        }
    }

    private fun coveredSource(
        id: String,
        name: String = id,
        oldestHoursAgo: Long,
        rules: HistoryRules = timeRules()
    ): WalkSource = source(
        id = id,
        name = name,
        lastOkAt = base,
        coverage = covered(newestAt = base, oldestAt = hoursAgo(oldestHoursAgo)),
        rules = rules
    )

    private suspend fun walk(
        pages: FakePages,
        store: FakeStore,
        clock: TestClock,
        request: WalkRequest,
        limits: WalkLimits = limits()
    ): WalkOutcome = LoadOlderWalker(pages, store, store, clock, limits).loadOlder(request)

    @Test
    fun `a walk reaches older stories and stops when enough are visible`() = runTest {
        val clock = TestClock(testScheduler, base)
        val store = FakeStore()
        val pages = FakePages(clock).apply { put("a", "main", stories("a", 11, 30)) }
        val source = coveredSource("a", oldestHoursAgo = 10)

        val outcome = walk(
            pages,
            store,
            clock,
            WalkRequest(view(hoursAgo(10)), listOf(source)),
            limits(want = 10)
        )

        assertEquals(WalkStop.ENOUGH, outcome.stop)
        assertEquals(3, outcome.requests)
        assertEquals(hoursAgo(23), outcome.horizon)
        assertEquals(13, store.keys().size)
        assertTrue(outcome.aside.isEmpty())
        assertEquals(FooterState.None, outcome.footer)
    }

    @Test
    fun `a full sitemap request budget with same time unfilled stories is not a failure`() =
        runTest {
            val clock = TestClock(testScheduler, base)
            val store = FakeStore()
            val boundary = hoursAgo(10)
            val publisher = FakePublisher(HistoryPager.Segments, pageSize = 1).apply {
                repeat(30) { index ->
                    add(FakeStory("same-day-$index", boundary, unfilled = true))
                }
            }
            val pages = FakePages(clock).apply { put("a", "main", publisher) }
            val source = coveredSource(
                "a",
                oldestHoursAgo = 10,
                rules = HistoryRules(
                    pager = HistoryPager.Segments,
                    pageSize = 1,
                    zone = ZoneId.of("UTC")
                )
            )

            val outcome = walk(
                pages,
                store,
                clock,
                WalkRequest(view(boundary), listOf(source)),
                limits(want = 30, rounds = 1, requests = 10)
            )

            assertEquals(10, outcome.requests)
            assertEquals(WalkStop.REQUEST_LIMIT, outcome.stop)
            assertTrue(outcome.aside.isEmpty())
            assertEquals(FooterState.Loading, outcome.footer)
            assertEquals(10, store.keys().size)
        }

    @Test
    fun `pages read before the time limit are saved and the next walk goes on from them`() =
        runTest {
            val clock = TestClock(testScheduler, base)
            val store = FakeStore()
            val boundary = hoursAgo(10)
            val publisher = FakePublisher(HistoryPager.Segments, pageSize = 2).apply {
                repeat(20) { index -> add(FakeStory("same-day-$index", boundary)) }
            }
            val pages = FakePages(clock).apply {
                put("a", "main", publisher)
                hang = { 5_000L }
            }
            val source = coveredSource(
                "a",
                oldestHoursAgo = 10,
                rules = HistoryRules(
                    pager = HistoryPager.Segments,
                    pageSize = 2,
                    zone = ZoneId.of("UTC")
                )
            )

            val outcome = walk(
                pages,
                store,
                clock,
                WalkRequest(view(boundary), listOf(source)),
                limits(totalSeconds = 12)
            )

            assertEquals(WalkStop.TIME_LIMIT, outcome.stop)
            assertEquals(4, store.keys().size)
            val saved = outcome.sources.single()
            assertTrue(saved.lists.single().coverage.top?.cursor is Cursor.Segments)

            walk(
                pages,
                store,
                clock,
                WalkRequest(view(boundary), listOf(saved)),
                limits(totalSeconds = 12)
            )

            assertEquals(8, store.keys().size)
        }

    @Test
    fun `case 3 one slow source is set aside at eight seconds while others continue`() =
        runTest {
            val clock = TestClock(testScheduler, base)
            val store = FakeStore()
            val pages = FakePages(clock).apply {
                put("down", "main", stories("down", 11, 30))
                put("fine", "main", stories("fine", 11, 30))
                hang = { id -> if (id == "down") 12_000L else 0L }
            }
            val down = coveredSource("down", name = "Down News", oldestHoursAgo = 10)
            val fine = coveredSource("fine", name = "Fine News", oldestHoursAgo = 10)

            val outcome = walk(
                pages,
                store,
                clock,
                WalkRequest(view(hoursAgo(10)), listOf(down, fine)),
                limits(want = 5, rounds = 4, requests = 6)
            )

            assertEquals(8_000L, testScheduler.currentTime)
            assertEquals(AsideReason.FAILED, outcome.aside["down"])
            assertNull(outcome.aside["fine"])
            assertEquals(FooterState.SomeSetAside(listOf("Down News")), outcome.footer)
            assertFalse(store.keys().containsAll(setOf("down-0", "down-1")))
            assertTrue(store.keys().contains("fine-0"))
            assertEquals(WalkStop.ENOUGH, outcome.stop)
        }

    @Test
    fun `case 5 all sources failing names every source in the footer`() = runTest {
        val clock = TestClock(testScheduler, base)
        val store = FakeStore().apply { add("store", "seen", hoursAgo(2)) }
        val pages = FakePages(clock).apply {
            put("a", "main", stories("a", 11, 10))
            put("b", "main", stories("b", 11, 10))
            up = { false }
        }
        val a = coveredSource("a", name = "Alpha", oldestHoursAgo = 10)
        val b = coveredSource("b", name = "Beta", oldestHoursAgo = 10)

        val outcome = walk(
            pages,
            store,
            clock,
            WalkRequest(view(hoursAgo(10)), listOf(a, b)),
            limits(want = 5, rounds = 4)
        )

        assertEquals(WalkStop.NOTHING_AVAILABLE, outcome.stop)
        assertEquals(setOf("Alpha", "Beta"), (outcome.footer as FooterState.Failed).sources.toSet())
        assertEquals(hoursAgo(10), outcome.horizon)
        assertEquals(2, outcome.requests)
        assertEquals(1, store.keys().size)
    }

    @Test
    fun `a blocked walk names every source it sets aside`() = runTest {
        val clock = TestClock(testScheduler, base)
        val store = FakeStore()
        val pages = FakePages(clock)
        val a = coveredSource("a", name = "Alpha", oldestHoursAgo = 10)
        val b = coveredSource("b", name = "Beta", oldestHoursAgo = 10)

        val outcome = walk(
            pages,
            store,
            clock,
            WalkRequest(
                view(hoursAgo(10)),
                listOf(a, b),
                network = NetworkState.MOBILE_DATA_OFF
            ),
            limits(want = 5)
        )

        assertEquals(WalkStop.BLOCKED, outcome.stop)
        assertEquals(
            mapOf("a" to AsideReason.BLOCKED, "b" to AsideReason.BLOCKED),
            outcome.aside
        )
        assertEquals(FooterState.Blocked(NetworkState.MOBILE_DATA_OFF), outcome.footer)
        assertEquals(0, outcome.requests)
        assertEquals(0, outcome.joinRequests)
        assertEquals(0, pages.requests())
    }

    @Test
    fun `a source that never proves coverage is named in the footer`() = runTest {
        val clock = TestClock(testScheduler, base)
        val store = FakeStore()
        val never = publisher(HistoryPager.Time(), pageSize = 5).apply {
            respond = { ListResult.NotModified }
        }
        val pages = FakePages(clock).apply { put("a", "main", never) }
        val source = source(
            id = "a",
            name = "Never Covered",
            lastOkAt = base,
            coverage = ListCoverage("main"),
            rules = timeRules()
        )

        val outcome = walk(
            pages,
            store,
            clock,
            WalkRequest(
                view(hoursAgo(10), aside = mapOf("a" to AsideReason.NOT_COVERED)),
                listOf(source)
            ),
            limits(want = 5)
        )

        assertEquals(WalkStop.NOTHING_AVAILABLE, outcome.stop)
        assertEquals(AsideReason.NOT_COVERED, outcome.aside["a"])
        assertEquals(FooterState.SomeSetAside(listOf("Never Covered")), outcome.footer)
        assertEquals(hoursAgo(10), outcome.horizon)
        assertEquals(0, outcome.requests)
        assertEquals(2, outcome.joinRequests)
        assertTrue(store.saves.isEmpty())
    }

    @Test
    fun `an out-of-date source that cannot catch up stays named in the footer`() =
        runTest {
            val clock = TestClock(testScheduler, base)
            val store = FakeStore()
            val stale = publisher(HistoryPager.Time(), pageSize = 5).apply {
                repeat(12) { index ->
                    add(FakeStory("old-$index", hoursAgo(2L + index)))
                }
            }
            val pages = FakePages(clock).apply { put("old", "main", stale) }
            val source = source(
                id = "old",
                name = "Stale News",
                lastOkAt = hoursAgo(30),
                coverage = covered(newestAt = hoursAgo(40), oldestAt = hoursAgo(50)),
                rules = timeRules()
            )

            val outcome = walk(
                pages,
                store,
                clock,
                WalkRequest(
                    view(hoursAgo(20), aside = mapOf("old" to AsideReason.OUT_OF_DATE)),
                    listOf(source)
                ),
                limits(want = 5, joinRequests = 1)
            )

            assertEquals(WalkStop.NOTHING_AVAILABLE, outcome.stop)
            assertEquals(AsideReason.OUT_OF_DATE, outcome.aside["old"])
            assertEquals(FooterState.SomeSetAside(listOf("Stale News")), outcome.footer)
            assertEquals(hoursAgo(20), outcome.horizon)
            assertEquals(0, outcome.requests)
            assertEquals(1, outcome.joinRequests)
            assertEquals(1, stale.requests)
        }

    @Test
    fun `case 19 hide read keeps looking then offers the unread footer`() = runTest {
        val clock = TestClock(testScheduler, base)
        val readAt = base.minus(Duration.ofHours(1))
        val store = FakeStore().apply {
            repeat(30) { index ->
                add("a", "a-$index", hoursAgo(11L + index), firstReadAt = readAt)
            }
        }
        val pages = FakePages(clock).apply { put("a", "main", stories("a", 11, 30)) }
        val source = coveredSource("a", oldestHoursAgo = 10)

        val outcome = walk(
            pages,
            store,
            clock,
            WalkRequest(view(hoursAgo(10)), listOf(source), hideRead = true),
            limits(want = 10, rounds = 6, requests = 4)
        )

        assertEquals(WalkStop.REQUEST_LIMIT, outcome.stop)
        assertEquals(4, outcome.requests)
        assertEquals(FooterState.NothingUnread, outcome.footer)
        assertTrue(outcome.horizon.isBefore(hoursAgo(10)))
    }

    @Test
    fun `case 20 a weekly list covers months with one request`() = runTest {
        val clock = TestClock(testScheduler, base)
        val store = FakeStore()
        val weekly = publisher(HistoryPager.Time(), pageSize = 5).apply {
            repeat(12) { index ->
                add(FakeStory("w-$index", base.minus(Duration.ofDays(7L * (index + 1)))))
            }
        }
        val pages = FakePages(clock).apply { put("w", "main", weekly) }
        val source = coveredSource("w", oldestHoursAgo = 7 * 24)

        val outcome = walk(
            pages,
            store,
            clock,
            WalkRequest(view(hoursAgo(7 * 24)), listOf(source)),
            limits(want = 3)
        )

        assertEquals(WalkStop.ENOUGH, outcome.stop)
        assertEquals(1, outcome.requests)
        assertTrue(outcome.horizon.isBefore(base.minus(Duration.ofDays(30))))
        assertEquals(5, store.keys().size)
    }

    @Test
    fun `case 21 a busy small-page source is the horizon source and is fetched first`() =
        runTest {
            val clock = TestClock(testScheduler, base)
            val store = FakeStore()
            val pages = FakePages(clock).apply {
                put("busy", "main", stories("busy", 3, 30))
                put("quiet", "main", stories("quiet", 41, 30))
            }
            val busy = coveredSource("busy", oldestHoursAgo = 2)
            val quiet = coveredSource("quiet", oldestHoursAgo = 40)

            val outcome = walk(
                pages,
                store,
                clock,
                WalkRequest(view(hoursAgo(2)), listOf(quiet, busy)),
                limits(want = 4, targetWindowHours = 2)
            )

            assertEquals(1, pages.publisher("busy", "main").requests)
            assertEquals(0, pages.publisher("quiet", "main").requests)
            assertEquals(WalkStop.ENOUGH, outcome.stop)
            assertEquals(hoursAgo(7), outcome.horizon)
            assertTrue(store.keys().contains("busy-0"))
            assertFalse(store.keys().contains("quiet-0"))
        }

    @Test
    fun `case 28 a daily limit sets the source aside and says try tomorrow`() = runTest {
        val clock = TestClock(testScheduler, base)
        val store = FakeStore()
        val limited = publisher(HistoryPager.Time(), pageSize = 5).apply {
            respond = { ListResult.Failed(FailureKind.RATE_LIMITED, detail = "daily_limit") }
        }
        val pages = FakePages(clock).apply { put("a", "main", limited) }
        val source = coveredSource("a", name = "Limit News", oldestHoursAgo = 10)

        val outcome = walk(
            pages,
            store,
            clock,
            WalkRequest(view(hoursAgo(10)), listOf(source)),
            limits(want = 5)
        )

        assertEquals(AsideReason.DAILY_LIMIT, outcome.aside["a"])
        assertEquals(FooterState.DailyLimit, outcome.footer)
        assertEquals(WalkStop.NOTHING_AVAILABLE, outcome.stop)
    }

    @Test
    fun `case 57 every source ended names the sources without history`() = runTest {
        val clock = TestClock(testScheduler, base)
        val store = FakeStore()
        val pages = FakePages(clock)
        val ended = source(
            id = "ended",
            name = "Ended News",
            lastOkAt = base,
            coverage = covered(
                newestAt = base,
                oldestAt = hoursAgo(100),
                end = EndEvidence(EndReason.EMPTY_PAGE, base)
            ),
            rules = timeRules()
        )
        val noHistory = source(
            id = "flat",
            name = "No History",
            lastOkAt = base,
            coverage = ListCoverage("main"),
            rules = timeRules(),
            kind = HistoryKind.NONE
        )

        val outcome = walk(
            pages,
            store,
            clock,
            WalkRequest(view(Instant.MIN), listOf(ended, noHistory)),
            limits(want = 5)
        )

        assertEquals(WalkStop.END, outcome.stop)
        assertEquals(FooterState.End(listOf("No History")), outcome.footer)
        assertTrue(outcome.aside.isEmpty())
        assertEquals(0, outcome.requests)
    }

    @Test
    fun `case 44 five category lists wait for all five and a shared story appears once`() =
        runTest {
            val clock = TestClock(testScheduler, base)
            val store = FakeStore()
            val pages = FakePages(clock)
            val listIds = listOf("a", "b", "c", "d", "e")
            for (id in listIds) {
                val fake = publisher(HistoryPager.Time(), pageSize = 5).apply {
                    repeat(10) { index ->
                        add(FakeStory("$id-$index", hoursAgo(11L + index)))
                    }
                    add(FakeStory("shared", hoursAgo(12)))
                }
                pages.put("five", id, fake)
            }
            val five = WalkSource(
                id = "five",
                name = "Five Lists",
                host = "host-five",
                historyKind = HistoryKind.FULL,
                joinsHome = true,
                lastOkAt = base,
                lists = listIds.map { id -> WalkList(id, timeRules(), ListCoverage(id)) }
            )
            val anchor = coveredSource("anchor", oldestHoursAgo = 10)

            val outcome = walk(
                pages,
                store,
                clock,
                WalkRequest(
                    view(hoursAgo(10), aside = mapOf("five" to AsideReason.NOT_COVERED)),
                    listOf(anchor, five)
                ),
                limits(want = 0)
            )

            assertEquals(WalkStop.ENOUGH, outcome.stop)
            assertEquals(5, outcome.joinRequests)
            assertNull(outcome.aside["five"])
            val updated = outcome.sources.first { it.id == "five" }
            assertTrue(updated.lists.all { it.coverage.top != null })
            assertTrue(
                store.saves.count { save ->
                    save.items.any { itemKey(it) == "shared" }
                } >= 2
            )
            assertEquals(1, store.keys().count { it == "shared" })
        }

    @Test
    fun `a run that keeps waiting ends at the overall time limit`() = runTest {
        val clock = TestClock(testScheduler, base)
        val store = FakeStore()
        val pages = FakePages(clock).apply {
            for (index in 0 until 24) {
                put("s$index", "main", stories("s$index", 11, 10))
            }
            hang = { 12_000L }
        }
        val sources = (0 until 24).map { index ->
            source(
                id = "s$index",
                host = "host-$index",
                lastOkAt = base,
                coverage = ListCoverage("main"),
                rules = timeRules()
            )
        }

        val outcome = walk(
            pages,
            store,
            clock,
            WalkRequest(
                view(
                    Instant.MIN,
                    aside = sources.associate { it.id to AsideReason.NOT_COVERED }
                ),
                sources
            ),
            limits(joinRequests = 24, parallel = 4)
        )

        assertEquals(20_000L, testScheduler.currentTime)
        assertEquals(WalkStop.TIME_LIMIT, outcome.stop)
        assertTrue(outcome.joinRequests <= 24)
    }

    @Test
    fun `the main rounds stop at the request limit`() = runTest {
        val clock = TestClock(testScheduler, base)
        val store = FakeStore()
        val pages = FakePages(clock).apply { put("a", "main", stories("a", 11, 60)) }
        val source = coveredSource("a", oldestHoursAgo = 10)

        val outcome = walk(
            pages,
            store,
            clock,
            WalkRequest(view(hoursAgo(10)), listOf(source)),
            limits(want = 1000, rounds = 20, requests = 12)
        )

        assertEquals(WalkStop.REQUEST_LIMIT, outcome.stop)
        assertEquals(12, outcome.requests)
        assertEquals(12, pages.requests())
    }

    @Test
    fun `one request per round goes to a single host`() = runTest {
        val clock = TestClock(testScheduler, base)
        val store = FakeStore()
        val pages = FakePages(clock).apply {
            for (id in listOf("a", "b", "c", "d")) {
                put(id, "main", stories(id, 11, 40))
            }
        }
        val sources = listOf("a", "b", "c", "d").map { id ->
            source(
                id = id,
                host = "shared-host",
                lastOkAt = base,
                coverage = covered(newestAt = base, oldestAt = hoursAgo(10)),
                rules = timeRules()
            )
        }

        val outcome = walk(
            pages,
            store,
            clock,
            WalkRequest(view(hoursAgo(10)), sources),
            limits(want = 1000, rounds = 6, requests = 8, parallel = 4)
        )

        assertEquals(WalkStop.ROUND_LIMIT, outcome.stop)
        assertEquals(6, outcome.requests)
        assertEquals(6, pages.requests())
    }
}
