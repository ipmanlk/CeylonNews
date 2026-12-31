package xyz.navinda.ceylonnews.ingest.timeline

import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The pure feed session: visible, held, released and the offline saved view. */
@OptIn(ExperimentalCoroutinesApi::class)
class FeedSessionTest {
    private val base = Instant.parse("2026-12-26T12:00:00Z")

    private fun hoursAgo(hours: Long): Instant = base.minus(Duration.ofHours(hours))

    private fun minutesAgo(minutes: Long): Instant = base.minus(Duration.ofMinutes(minutes))

    private fun limits(
        want: Int = 5,
        rounds: Int = 6,
        requests: Int = 12,
        joinRequests: Int = 24,
        parallel: Int = 4,
        catchUpRounds: Int = 8,
        outOfDateHours: Long = 6,
        targetWindowHours: Long = 24
    ): WalkLimits = WalkLimits(
        want = want,
        rounds = rounds,
        requests = requests,
        joinRequests = joinRequests,
        parallel = parallel,
        total = Duration.ofSeconds(20),
        perRequest = Duration.ofSeconds(8),
        catchUpRounds = catchUpRounds,
        outOfDateAfter = Duration.ofHours(outOfDateHours),
        targetWindow = Duration.ofHours(targetWindowHours)
    )

    private fun timeStories(
        prefix: String,
        fromHours: Long,
        count: Int,
        pageSize: Int = 5
    ): FakePublisher = publisher(HistoryPager.Time(), pageSize).also { fake ->
        repeat(count) { index ->
            fake.add(FakeStory("$prefix-${fromHours + index}", hoursAgo(fromHours + index)))
        }
    }

    private suspend fun expectedVisible(
        session: FeedSession,
        store: FakeStore
    ): List<StoredStory> {
        val query = session.view
        return store.stories(session.displayIds)
            .filter { it.rowId <= query.snapshotRow }
            .filter { it.rowId !in query.held }
            .filter { it.sortAt > query.horizon }
            .filter { story ->
                !session.hideRead || story.firstReadAt == null ||
                    !story.firstReadAt.isBefore(query.readBefore)
            }
            .sortedWith(
                compareByDescending<StoredStory> { it.sortAt }.thenByDescending { it.rowId }
            )
    }

    private suspend fun expectedHeld(
        session: FeedSession,
        store: FakeStore,
        oldSnapshot: Long,
        oldHorizon: Instant
    ): Set<Long> = store.stories(session.displayIds)
        .filter { it.rowId > oldSnapshot && it.sortAt > oldHorizon }
        .map { it.rowId }
        .toSet()

    @Test
    fun `case 41 an out-of-date source catches up and holds new stories`() =
        runTest {
            val clock = TestClock(testScheduler, base)
            val store = FakeStore().apply {
                repeat(6) { index -> add("a", "a-$index", hoursAgo(1L + index)) }
            }
            val pages = FakePages(clock).apply {
                put("a", "main", timeStories("a", 21, 20))
                put("b", "main", timeStories("b", 13, 30))
            }
            val a = source(
                id = "a",
                name = "Alpha",
                lastOkAt = minutesAgo(5),
                coverage = covered(
                    newestAt = minutesAgo(5),
                    oldestAt = hoursAgo(20)
                ),
                rules = timeRules()
            )
            val b = source(
                id = "b",
                name = "Beta",
                lastOkAt = hoursAgo(7),
                coverage = covered(
                    newestAt = hoursAgo(7),
                    oldestAt = hoursAgo(12)
                ),
                rules = timeRules()
            )

            val session = FeedSession.start(
                listOf(a, b),
                FeedScreen.HOME,
                store,
                clock,
                limits = limits(want = 3)
            )
            assertEquals(AsideReason.OUT_OF_DATE, session.view.aside["b"])
            assertEquals(hoursAgo(20), session.view.horizon)
            val before = session.visible(store)
            assertEquals(6, before.size)
            val old = session.view

            val loaded = session.loadOlder(
                LoadOlderWalker(pages, store, store, clock, limits(want = 3)),
                store
            )
            val after = loaded.session

            assertNull(after.view.aside["b"])
            val held = expectedHeld(after, store, old.snapshotRow, old.horizon)
            assertTrue(held.isNotEmpty())
            assertEquals(held, after.view.held)
            assertTrue(store.keys().contains("b-13"))
            assertTrue(store.contains("b-19"))
            assertFalse(after.visible(store).any { it.rowId in held })
            assertTrue(after.view.horizon.isBefore(old.horizon))
            val grew = after.visible(store)
            assertEquals(before, grew.take(before.size))

            val released = after.release(store)
            assertTrue(released.view.held.isEmpty())
            assertEquals(expectedVisible(released, store), released.visible(store))
            assertTrue(released.visible(store).any { it.key == "b-13" })
        }

    @Test
    fun `case 4 a failed source recovers, rejoins and its missed stories are held`() = runTest {
        val clock = TestClock(testScheduler, base)
        val store = FakeStore().apply {
            repeat(6) { index -> add("a", "a-$index", hoursAgo(1L + index)) }
        }
        val pages = FakePages(clock).apply {
            put("a", "main", timeStories("a", 21, 40))
            put("b", "main", timeStories("b", 13, 40))
            hang = { id -> if (id == "b") 12_000L else 0L }
        }
        val a = source(
            id = "a",
            name = "Alpha",
            lastOkAt = minutesAgo(5),
            coverage = covered(newestAt = minutesAgo(5), oldestAt = hoursAgo(20)),
            rules = timeRules()
        )
        val b = source(
            id = "b",
            name = "Beta",
            lastOkAt = minutesAgo(5),
            coverage = covered(newestAt = minutesAgo(5), oldestAt = hoursAgo(12)),
            rules = timeRules()
        )
        val walker = LoadOlderWalker(pages, store, store, clock, limits(want = 10, rounds = 4))
        val session = FeedSession.start(
            listOf(a, b),
            FeedScreen.HOME,
            store,
            clock,
            limits = limits()
        )

        val first = session.loadOlder(walker, store)
        assertEquals(8_000L, testScheduler.currentTime)
        assertEquals(AsideReason.FAILED, first.session.view.aside["b"])
        assertTrue(first.session.view.horizon.isBefore(hoursAgo(20)))
        val old = first.session.view
        val before = first.session.visible(store)

        pages.hang = { 0L }
        val second = first.session.loadOlder(walker, store)
        val after = second.session

        assertNull(after.view.aside["b"])
        val held = expectedHeld(after, store, old.snapshotRow, old.horizon)
        assertTrue(held.isNotEmpty())
        assertEquals(held, after.view.held)
        assertFalse(after.visible(store).any { it.rowId in held })
        assertEquals(before, after.visible(store).take(before.size))

        val released = after.release(store)
        assertEquals(expectedVisible(released, store), released.visible(store))
    }

    @Test
    fun `case 55 a failed load leaves the list and a later load adds older stories`() =
        runTest {
            val clock = TestClock(testScheduler, base)
            val store = FakeStore().apply {
                repeat(6) { index -> add("a", "a-$index", hoursAgo(1L + index)) }
            }
            val pages = FakePages(clock).apply { put("a", "main", timeStories("a", 21, 30)) }
            val a = source(
                id = "a",
                name = "Alpha",
                lastOkAt = minutesAgo(5),
                coverage = covered(newestAt = minutesAgo(5), oldestAt = hoursAgo(20)),
                rules = timeRules()
            )
            val walker = LoadOlderWalker(pages, store, store, clock, limits(want = 3))
            val session = FeedSession.start(
                listOf(a),
                FeedScreen.HOME,
                store,
                clock,
                limits = limits()
            )
            val before = session.visible(store)

            pages.up = { false }
            val dropped = session.loadOlder(walker, store)
            assertEquals(FooterState.Failed(listOf("Alpha")), dropped.footer)
            assertEquals(before, dropped.session.visible(store))
            assertEquals(session.view.horizon, dropped.session.view.horizon)

            pages.up = { true }
            val resumed = dropped.session.loadOlder(walker, store)
            val after = resumed.session.visible(store)
            assertEquals(before, after.take(before.size))
            assertTrue(after.size > before.size)
            assertTrue(after.drop(before.size).all { it.sortAt <= before.last().sortAt })
        }

    @Test
    fun `the saved view shows all stories and reconnecting restores the horizon`() = runTest {
        val clock = TestClock(testScheduler, base)
        val store = FakeStore().apply {
            repeat(6) { index -> add("a", "a-$index", hoursAgo(1L + index)) }
            add("a", "a-deep", hoursAgo(100))
        }
        val pages = FakePages(clock).apply { put("a", "main", timeStories("a", 21, 30)) }
        val a = source(
            id = "a",
            name = "Alpha",
            lastOkAt = minutesAgo(5),
            coverage = covered(newestAt = minutesAgo(5), oldestAt = hoursAgo(20)),
            rules = timeRules()
        )
        val walker = LoadOlderWalker(pages, store, store, clock, limits(want = 3))
        val session = FeedSession.start(listOf(a), FeedScreen.HOME, store, clock, limits = limits())
        val before = session.visible(store)
        assertFalse(before.any { it.key == "a-deep" })

        val saved = session.loadOlder(walker, store, network = NetworkState.OFFLINE)
        assertEquals(FooterState.Blocked(NetworkState.OFFLINE), saved.footer)
        assertEquals(Instant.MIN, saved.session.view.horizon)
        assertEquals(hoursAgo(20), saved.session.view.onlineHorizon)
        assertTrue(saved.session.visible(store).any { it.key == "a-deep" })
        assertEquals(before, saved.session.visible(store).take(before.size))

        val back = saved.session.reconnect(deepestSeenAt = base)
        assertEquals(FooterState.None, back.footer)
        assertEquals(hoursAgo(20), back.session.view.horizon)
        assertEquals(before, back.session.visible(store))

        val stayed = saved.session.reconnect(deepestSeenAt = hoursAgo(100))
        assertEquals(FooterState.BackOnline, stayed.footer)
        assertEquals(Instant.MIN, stayed.session.view.horizon)
        assertEquals(saved.session.visible(store), stayed.session.visible(store))
    }

    @Test
    fun `hide read hides only stories read before the session began`() = runTest {
        val clock = TestClock(testScheduler, base)
        val store = FakeStore().apply {
            repeat(6) { index -> add("a", "a-$index", hoursAgo(1L + index)) }
            markRead("a-0", hoursAgo(10))
            markRead("a-1", base.plusSeconds(30))
        }
        val a = source(
            id = "a",
            name = "Alpha",
            lastOkAt = minutesAgo(5),
            coverage = covered(newestAt = minutesAgo(5), oldestAt = hoursAgo(20)),
            rules = timeRules()
        )
        val session = FeedSession.start(
            listOf(a),
            FeedScreen.HOME,
            store,
            clock,
            hideRead = true,
            readBefore = base,
            limits = limits()
        )

        val visible = session.visible(store)
        assertFalse(visible.any { it.key == "a-0" })
        assertTrue(visible.any { it.key == "a-1" })
        assertEquals(5, visible.size)
    }

    @Test
    fun `start marks uncovered and far older sources aside and takes the newest frontier`() =
        runTest {
            val clock = TestClock(testScheduler, base)
            val store = FakeStore()
            val coveredSource = source(
                id = "ok",
                name = "OK",
                lastOkAt = minutesAgo(5),
                coverage = covered(newestAt = minutesAgo(5), oldestAt = hoursAgo(20)),
                rules = timeRules()
            )
            val uncovered = source(
                id = "new",
                name = "New",
                lastOkAt = minutesAgo(5),
                coverage = ListCoverage("main"),
                rules = timeRules()
            )
            val old = source(
                id = "old",
                name = "Old",
                lastOkAt = hoursAgo(30),
                coverage = covered(newestAt = hoursAgo(30), oldestAt = hoursAgo(40)),
                rules = timeRules()
            )

            val session = FeedSession.start(
                listOf(coveredSource, uncovered, old),
                FeedScreen.HOME,
                store,
                clock,
                limits = limits()
            )
            assertEquals(AsideReason.NOT_COVERED, session.view.aside["new"])
            assertEquals(AsideReason.OUT_OF_DATE, session.view.aside["old"])
            assertEquals(hoursAgo(20), session.view.horizon)
            assertEquals(base, session.view.readBefore)
        }

    @Test
    fun `a source whose newest page proves nothing does not hide the others`() = runTest {
        val clock = TestClock(testScheduler, base)
        val store = FakeStore().apply {
            repeat(12) { index -> add("a", "a-$index", hoursAgo(1L + index)) }
            repeat(4) { index -> add("b", "b-$index", minutesAgo(10L + index)) }
        }
        val a = source(
            id = "a",
            lastOkAt = base,
            coverage = covered(newestAt = base, oldestAt = hoursAgo(12)),
            rules = timeRules()
        )
        val b = source(
            id = "b",
            lastOkAt = base,
            coverage = covered(newestAt = base, oldestAt = base),
            rules = timeRules()
        )

        val session = FeedSession.start(listOf(a, b), FeedScreen.HOME, store, clock)

        assertEquals(hoursAgo(12), session.view.horizon)
        assertEquals(setOf("b"), session.view.aside.keys)
        assertEquals(15, session.visible(store).size)
    }

    @Test
    fun `a lone source that proves nothing still opens on its stored stories`() = runTest {
        val clock = TestClock(testScheduler, base)
        val store = FakeStore().apply {
            repeat(4) { index -> add("b", "b-$index", minutesAgo(10L + index)) }
        }
        val b = source(
            id = "b",
            lastOkAt = base,
            coverage = covered(newestAt = base, oldestAt = base),
            rules = timeRules()
        )

        val session = FeedSession.start(listOf(b), FeedScreen.SOURCE, store, clock)

        assertEquals(4, session.visible(store).size)
    }
}
