package xyz.navinda.ceylonnews.ingest.timeline

import java.time.Duration
import java.time.Instant
import kotlin.random.Random
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Seeded sessions over one to five publishers. Every seed mixes joining, sources with
 * several lists, sources out of date for days, pages that take more than one request,
 * two screens walking one source at once and cleanup between steps. After every step
 * the visible stories must match the session view and only grow at the older end, and
 * no source taking part may have a listed story above the horizon the feed lacks.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TimelineSessionFuzzTest {
    private val base = Instant.parse("2026-12-26T12:00:00Z")
    private val walkLimits = WalkLimits(
        want = 8,
        rounds = 4,
        requests = 8,
        joinRequests = 16,
        parallel = 3,
        total = Duration.ofSeconds(20),
        perRequest = Duration.ofSeconds(8),
        catchUpRounds = 5,
        outOfDateAfter = Duration.ofHours(6),
        targetWindow = Duration.ofHours(12),
        maxHeld = 500
    )

    @Test
    fun `seeded sessions keep the reading invariants`() = runTest {
        val started = TimeSource.Monotonic.markNow()
        val stats = Stats()
        for (seed in 1..200) runSession(seed, stats)
        assertTrue("no seed held a story above the horizon", stats.held > 0)
        assertTrue("no seed joined a list without coverage", stats.joins > 0)
        assertTrue("no seed walked several lists", stats.multiList > 0)
        assertTrue("no seed had a source out of date", stats.outOfDate > 0)
        assertTrue("no page needed several requests", stats.multiRequest > 0)
        assertTrue("no seed ran two screens at once", stats.concurrent > 0)
        assertTrue(
            "the seeded sessions took too long",
            started.elapsedNow() < 20.seconds
        )
    }

    private suspend fun TestScope.runSession(seed: Int, stats: Stats) {
        val random = Random(seed)
        val clock = TestClock(testScheduler, base)
        val store = FakeStore()
        val pages = FakePages(clock)
        val screen = if (random.nextInt(3) == 0) FeedScreen.SOURCE else FeedScreen.HOME
        val count = random.nextInt(1, 6)
        val outOfDate = count >= 2 && random.nextInt(3) == 0
        val outOfDateIndex = if (outOfDate) random.nextInt(1, count) else -1
        val sources = (0 until count).map { index ->
            val id = "s$index"
            val host = if (index > 0 && random.nextInt(5) == 0) "host-s0" else "host-$id"
            makeSource(random, pages, store, id, host, index, outOfDateIndex, screen)
        }
        if (sources.any { it.lists.size > 1 }) stats.multiList++
        val hideRead = random.nextBoolean()
        var session = FeedSession.start(
            sources,
            screen,
            store,
            clock,
            hideRead = hideRead,
            readBefore = base,
            limits = walkLimits
        )
        if (session.view.aside.values.any { it == AsideReason.NOT_COVERED }) stats.joins++
        if (session.view.aside.values.any { it == AsideReason.OUT_OF_DATE }) stats.outOfDate++
        assertVisible(seed, session, store)
        checkParticipants(seed, session, pages, store)

        var previous = session.visible(store)
        var walks = 0
        var fresh = 0
        var concurrent = false
        val walker = LoadOlderWalker(pages, store, store, clock, walkLimits)

        repeat(6) {
            when (random.nextInt(100)) {
                in 0 until 45 -> {
                    val loaded = load(seed, session, walker, store)
                    stats.held += (loaded.session.view.held - session.view.held).size
                    if (loaded.requests >= 3) stats.multiRequest++
                    val old = previous
                    val visible = loaded.session.visible(store)
                    assertTrue(
                        "seed $seed lost stories at the top of the list",
                        visible.take(old.size) == old
                    )
                    session = loaded.session
                    previous = visible
                    walks++
                }

                in 45 until 58 -> {
                    val id = sources.random(random).id
                    store.add(
                        id,
                        "$id-fresh-$fresh",
                        base.minus(Duration.ofSeconds(random.nextLong(20, 600)))
                    )
                    fresh++
                    assertEquals(previous, session.visible(store))
                }

                in 58 until 69 -> {
                    val released = session.release(store)
                    assertTrue(released.view.held.isEmpty())
                    assertEquals(expectedVisible(released, store), released.visible(store))
                    session = released
                    previous = session.visible(store)
                }

                in 69 until 79 -> {
                    val visible = session.visible(store)
                    if (visible.isNotEmpty()) {
                        val at = if (random.nextBoolean()) base.minusNanos(1) else clock.now()
                        store.markRead(visible.random(random).key, at)
                    }
                    previous = session.visible(store)
                }

                in 79 until 87 -> {
                    store.trim(session.sources.map { it.id }.toSet(), session.view.horizon)
                }

                else -> {
                    if (!concurrent) {
                        concurrent = twoScreens(random, seed, sources, pages, store, clock)
                    }
                }
            }
            assertTrue("seed $seed moved the horizon newer", session.view.horizon <= base)
            assertVisible(seed, session, store)
            checkParticipants(seed, session, pages, store)
        }
        if (walks < 2) {
            val loaded = load(seed, session, walker, store)
            stats.held += (loaded.session.view.held - session.view.held).size
            session = loaded.session
        }
        if (concurrent) stats.concurrent++
    }

    /** Builds one publisher, its lists, the coverage it starts with and its stored stories. */
    private fun makeSource(
        random: Random,
        pages: FakePages,
        store: FakeStore,
        id: String,
        host: String,
        index: Int,
        outOfDateIndex: Int,
        screen: FeedScreen
    ): WalkSource {
        val kind = when {
            index == 0 && screen == FeedScreen.HOME -> HistoryKind.FULL
            random.nextInt(10) == 0 -> HistoryKind.NONE
            random.nextInt(6) == 0 -> HistoryKind.COSTLY
            else -> HistoryKind.FULL
        }
        if (kind == HistoryKind.NONE) {
            return WalkSource(
                id,
                id,
                host,
                HistoryKind.NONE,
                joinsHome = random.nextBoolean(),
                lastOkAt = base.minus(Duration.ofMinutes(2))
            )
        }
        val joinsHome = (index == 0 && screen == FeedScreen.HOME) || random.nextBoolean()
        val listIds = when {
            random.nextInt(4) == 0 -> listOf("main", "more", "third")
            random.nextInt(3) == 0 -> listOf("main", "more")
            else -> listOf("main")
        }
        val outOfDate = index == outOfDateIndex
        val joinIndex = if (!outOfDate && random.nextInt(4) == 0) {
            random.nextInt(listIds.size)
        } else {
            -1
        }
        val lastOkAt = if (outOfDate) {
            base.minus(Duration.ofDays(3))
        } else {
            base.minus(Duration.ofMinutes(2))
        }
        var shared: FakeStory? = null
        val lists = mutableListOf<WalkList>()
        for ((listIndex, listId) in listIds.withIndex()) {
            val pageSize = random.nextInt(2, 6)
            val rules = if (random.nextBoolean()) timeRules(pageSize) else pageRules(pageSize)
            val fake = publisher(rules.pager, pageSize)
            var at = base.minus(Duration.ofMinutes(random.nextLong(1, 90)))
            repeat(random.nextInt(10, 26)) {
                fake.add(FakeStory("$id-$listId-$it", at))
                at = at.minus(Duration.ofMinutes(random.nextLong(30, 150)))
            }
            repeat(random.nextInt(0, 3)) {
                fake.stories[random.nextInt(fake.stories.size)].rejected = true
            }
            if (listIndex > 0) {
                shared?.let { if (random.nextInt(3) == 0) fake.add(it) }
            } else {
                shared = fake.stories[random.nextInt(3, fake.stories.size)]
            }
            pages.put(id, listId, fake)
            val uncovered = listIndex == joinIndex
            val coverage = when {
                uncovered -> ListCoverage(listId)

                outOfDate -> covered(
                    listId,
                    newestAt = lastOkAt,
                    oldestAt = lastOkAt.minus(Duration.ofDays(1))
                )

                else -> {
                    val pick = random.nextInt(2, fake.stories.size - 1)
                    covered(listId, newestAt = base, oldestAt = fake.stories[pick].at)
                }
            }
            if (!uncovered) seedStories(store, id, fake, coverage)
            store.coverages[id to listId] = coverage
            lists += WalkList(listId, rules, coverage)
        }
        return WalkSource(id, id, host, kind, joinsHome, lastOkAt, lists)
    }

    /** Stores the stories the coverage range claims to have read already. */
    private fun seedStories(
        store: FakeStore,
        id: String,
        fake: FakePublisher,
        coverage: ListCoverage
    ) {
        val top = coverage.top ?: return
        for (story in fake.stories) {
            if (story.rejected) continue
            if (story.at.isBefore(top.oldestAt) || story.at.isAfter(top.newestAt)) continue
            store.add(id, story.key, story.at)
        }
    }

    private suspend fun TestScope.load(
        seed: Int,
        session: FeedSession,
        walker: LoadOlderWalker,
        store: FakeStore
    ): LoadOutcome {
        val before = session.view
        val start = testScheduler.currentTime
        val loaded = session.loadOlder(walker, store)
        val elapsed = testScheduler.currentTime - start
        assertTrue("seed $seed took $elapsed ms", elapsed <= walkLimits.total.toMillis())
        assertTrue(
            "seed $seed made ${loaded.requests} requests",
            loaded.requests <= walkLimits.requests
        )
        assertTrue(
            "seed $seed made ${loaded.joinRequests} joining requests",
            loaded.joinRequests <= walkLimits.joinRequests
        )
        val next = loaded.session
        assertTrue("seed $seed moved the horizon newer", next.view.horizon <= before.horizon)
        assertTrue("seed $seed went back in rows", next.view.snapshotRow >= before.snapshotRow)
        val late = store.stories(next.displayIds)
            .filter { it.rowId > before.snapshotRow && it.sortAt > before.horizon }
            .map { it.rowId }
            .toSet()
        assertEquals(
            "seed $seed held the wrong rows",
            before.held + late,
            next.view.held
        )
        return loaded
    }

    /** Two source screens walk one pipeline on real threads, as two devices would. */
    private suspend fun twoScreens(
        random: Random,
        seed: Int,
        sources: List<WalkSource>,
        pages: FakePages,
        store: FakeStore,
        clock: TestClock
    ): Boolean {
        val joiners = sources.filter { it.takesPart(FeedScreen.SOURCE) }
        if (joiners.isEmpty()) return false
        val chosen = joiners.random(random)
        val dbLists = chosen.lists.map { list ->
            list.copy(coverage = store.coverages[chosen.id to list.id] ?: list.coverage)
        }
        val fresh = chosen.copy(lists = dbLists)
        if (fresh.frontier() == Frontier.Ended) return false
        val first = FeedSession.start(
            listOf(fresh),
            FeedScreen.SOURCE,
            store,
            clock,
            limits = walkLimits
        )
        val second = FeedSession.start(
            listOf(fresh),
            FeedScreen.SOURCE,
            store,
            clock,
            limits = walkLimits
        )
        val savesBefore = store.saves.size
        pages.pause = { _, _ -> 1L }
        val outcomes = withContext(Dispatchers.Default) {
            coroutineScope {
                listOf(
                    async { first.loadOlder(walker(pages, store, clock), store) },
                    async { second.loadOlder(walker(pages, store, clock), store) }
                ).awaitAll()
            }
        }
        pages.pause = { _, _ -> 0L }
        assertTrue(
            "seed $seed: two screens wrote nothing",
            store.saves.size > savesBefore
        )
        assertFalse(
            "seed $seed: two screens overwrote each other's coverage",
            store.saves.drop(savesBefore).any { it.changed }
        )
        for (outcome in outcomes) {
            assertTrue(outcome.requests <= walkLimits.requests)
            assertTrue(outcome.joinRequests <= walkLimits.joinRequests)
        }
        return true
    }

    private fun walker(pages: FakePages, store: FakeStore, clock: TestClock): LoadOlderWalker =
        LoadOlderWalker(pages, store, store, clock, walkLimits)

    private suspend fun assertVisible(seed: Int, session: FeedSession, store: FakeStore) {
        val visible = session.visible(store)
        assertEquals("seed $seed showed stories out of order", sorted(visible), visible)
        assertEquals(
            "seed $seed showed something other than the view allows",
            expectedVisible(session, store),
            visible
        )
        assertFalse(
            "seed $seed showed a held story",
            visible.any { it.rowId in session.view.held }
        )
    }

    /** Every source taking part must have stored its listed stories above the horizon. */
    private fun checkParticipants(
        seed: Int,
        session: FeedSession,
        pages: FakePages,
        store: FakeStore
    ) {
        val horizon = session.view.horizon
        for (source in session.sources) {
            if (!source.takesPart(session.screen) || source.id in session.view.aside) continue
            for (story in pages.listed(source.id)) {
                if (story.rejected || !story.at.isAfter(horizon)) continue
                assertTrue(
                    "seed $seed: ${source.id} missed ${story.key} above the horizon",
                    store.seen(story.key)
                )
            }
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
            .filter {
                !session.hideRead || it.firstReadAt == null ||
                    !it.firstReadAt.isBefore(query.readBefore)
            }
            .sortedWith(order())
    }

    private fun sorted(stories: List<StoredStory>): List<StoredStory> =
        stories.sortedWith(order())

    private fun order(): Comparator<StoredStory> =
        compareByDescending<StoredStory> { it.sortAt }.thenByDescending { it.rowId }

    private class Stats {
        var held = 0
        var joins = 0
        var multiList = 0
        var outOfDate = 0
        var multiRequest = 0
        var concurrent = 0
    }
}
