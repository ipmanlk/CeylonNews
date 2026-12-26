package xyz.navinda.ceylonnews.ingest.timeline

import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.engine.FailureKind
import xyz.navinda.ceylonnews.ingest.engine.Item
import xyz.navinda.ceylonnews.ingest.engine.ListResult
import xyz.navinda.ceylonnews.ingest.engine.TimePrecision

/**
 * Drives the newest-page recorder, the history walker, the load-older walker and the feed
 * session over fake publishers that publish, delete, pin, re-date, fail, slow down, repeat
 * pages, change their page size and go away. Every seed compares the stored stories with
 * the publisher's own list, never with the walker's account of itself.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TimelineSimulatorTest {
    private val base: Instant = Instant.parse("2026-12-26T12:00:00Z")
    private val zone = ZoneOffset.UTC

    @Test
    fun `random publishers keep every scrolling rule`() {
        val seeds = setting("timeline.simulator.seeds", 500)
        val start = setting("timeline.simulator.start", 0)
        val threads = setting("timeline.simulator.threads", 1).coerceIn(1, 2)
        val stats = SimStats()
        val failures = ConcurrentLinkedQueue<String>()
        val started = System.nanoTime()
        if (threads == 1) {
            for (seed in start until start + seeds) runOneChecked(seed, stats, failures)
        } else {
            val pool = Executors.newFixedThreadPool(threads)
            val done = CountDownLatch(seeds)
            for (seed in start until start + seeds) {
                pool.submit {
                    try {
                        runOneChecked(seed, stats, failures)
                    } finally {
                        done.countDown()
                    }
                }
            }
            done.await()
            pool.shutdown()
        }
        val seconds = (System.nanoTime() - started) / 1_000_000_000.0
        println(
            (
                "timeline simulator: $seeds seeds, $threads thread(s), " +
                    "%.2f s, held=${stats.held.get()}, gaps=${stats.gaps.get()}, " +
                    "joined=${stats.joined.get()}, multiList=${stats.multiList.get()}, " +
                    "outOfOrder=${stats.outOfOrder.get()}, rough=${stats.rough.get()}, " +
                    "slow=${stats.slow.get()}, repeated=${stats.repeated.get()}, " +
                    "trimmed=${stats.trimmed.get()}, changed=${stats.changed.get()}"
                ).format(seconds)
        )
        if (failures.isNotEmpty()) {
            val first = failures.first()
            val shown = failures.take(5).joinToString("\n")
            fail("$first\n${failures.size} failing seed(s):\n$shown")
        }
        assertTrue("no seed held a late story", stats.held.get() > 0)
        assertTrue("no seed closed a gap", stats.gaps.get() > 0)
        assertTrue("no seed joined a list", stats.joined.get() > 0)
        assertTrue("no seed had several lists", stats.multiList.get() > 0)
        assertTrue("no seed had an out-of-order list", stats.outOfOrder.get() > 0)
        assertTrue("no seed had rough times", stats.rough.get() > 0)
        assertTrue("no seed had a slow answer", stats.slow.get() > 0)
        assertTrue("no seed repeated its last page", stats.repeated.get() > 0)
        assertTrue("no seed trimmed its storage", stats.trimmed.get() > 0)
        assertTrue("no save was changed by another writer", stats.changed.get() > 0)
        assertTrue("the simulator took too long", seconds < 900.0)
    }

    private fun runOneChecked(seed: Int, stats: SimStats, failures: ConcurrentLinkedQueue<String>) {
        try {
            runTest { runSeed(seed, stats) }
        } catch (error: AssertionError) {
            failures += "seed $seed: ${error.message}"
        } catch (error: Exception) {
            failures += "seed $seed: ${error::class.simpleName}: ${error.message}"
        }
    }

    private suspend fun TestScope.runSeed(seed: Int, stats: SimStats) {
        val random = Random(seed)
        val clock = SimClock(base)
        val store = SimStore()
        val pages = SimPages(clock, mutableMapOf())
        fun now(): Instant = clock.instant
        val sources = buildSources(random, pages, store, seed, stats)
        refreshAll(sources, pages, store, now(), seed, stats)
        val limits = simulatorLimits()
        // Each seed gets its own gate: a shared one would let concurrent seeds wait on
        // each other's pipelines and trip the virtual-time limit while doing so.
        val gate = PipelineGate()
        val hideRead = random.nextInt(5) == 0
        var session = FeedSession.start(
            sources.map { it.walkSource(store) },
            FeedScreen.SOURCE,
            store,
            clock,
            hideRead = hideRead,
            readBefore = now(),
            limits = limits
        )
        var visible = session.visible(store)
        checkSession(seed, session, store, sources, pages, now())
        if (session.view.aside.values.any { it == AsideReason.NOT_COVERED }) {
            stats.joined.incrementAndGet()
        }
        if (sources.any { it.lists.size > 1 }) stats.multiList.incrementAndGet()

        clock.advance(Duration.ofMinutes(random.nextLong(3, 180)))
        publishGap(random, sources, pages, store, now(), stats)
        val walked = load(seed, session, sources, pages, store, clock, limits, gate, null, stats)
        session = walked
        visible = session.visible(store)

        repeat(9) { action ->
            clock.advance(
                if (random.nextInt(3) == 0) {
                    Duration.ofDays(random.nextLong(1, 4))
                } else {
                    Duration.ofMinutes(random.nextLong(1, 360))
                }
            )
            when (random.nextInt(100)) {
                in 0 until 36 -> {
                    val changed = changedOnce(random, seed, store)
                    val next = load(
                        seed, session, sources, pages, store, clock, limits, gate,
                        changed, stats
                    )
                    val before = visible
                    val after = next.visible(store)
                    assertTrue(
                        "seed $seed lost stories at the top of the list",
                        after.take(before.size) == before
                    )
                    session = next
                    visible = after
                }

                in 36 until 54 -> {
                    mutate(random, sources, now())
                    refreshAll(sources, pages, store, now(), seed, stats)
                    assertEquals(
                        "seed $seed changed the visible list by a refresh",
                        visible,
                        session.visible(store)
                    )
                }

                in 54 until 64 -> mutate(random, sources, now())

                in 64 until 74 -> {
                    session = FeedSession.start(
                        sources.map { it.walkSource(store) },
                        FeedScreen.SOURCE,
                        store,
                        clock,
                        hideRead = hideRead,
                        readBefore = now(),
                        limits = limits
                    )
                    visible = session.visible(store)
                    if (session.view.aside.values.any { it == AsideReason.NOT_COVERED }) {
                        stats.joined.incrementAndGet()
                    }
                }

                in 74 until 79 -> {
                    session = session.release(store)
                    visible = session.visible(store)
                }

                in 79 until 86 -> {
                    cleanup(random, sources, store, now(), stats)
                    session = FeedSession.start(
                        sources.map { it.walkSource(store) },
                        FeedScreen.SOURCE,
                        store,
                        clock,
                        hideRead = hideRead,
                        readBefore = now(),
                        limits = limits
                    )
                    visible = session.visible(store)
                }

                in 86 until 93 -> {
                    readOne(random, session, store)
                    visible = session.visible(store)
                }

                else -> {
                    cleanup(random, sources, store, now(), stats)
                    session = session.release(store)
                    visible = session.visible(store)
                }
            }
            checkSession(seed, session, store, sources, pages, now())
            assertTrue("seed $seed went below the snapshot", visible.size <= store.allRows().size)
        }
        settle(seed, session, sources, pages, store, clock, limits, gate, now(), stats)
    }

    private fun buildSources(
        random: Random,
        pages: SimPages,
        store: SimStore,
        seed: Int,
        stats: SimStats
    ): List<SimSource> {
        val count = if (seed % 11 == 0) 1 else random.nextInt(2, 5)
        return (0 until count).map { sourceIndex ->
            val id = "s$sourceIndex"
            val host = "host-$id"
            val listCount = if (sourceIndex == 0) random.nextInt(1, 3) else random.nextInt(1, 4)
            val lists = mutableListOf<SimList>()
            var shared: SimStory? = null
            for (listIndex in 0 until listCount) {
                val listId = "list$listIndex"
                val pager = pickPager(random, sourceIndex, listIndex, seed)
                val size = when (pager) {
                    is HistoryPager.Offsets -> pager.step
                    else -> random.nextInt(2, 7)
                }
                val slack = if (pager.canHaveSlack()) {
                    if (random.nextInt(3) == 0) {
                        Duration.ofMinutes(random.nextLong(5, 120))
                    } else {
                        Duration.ZERO
                    }
                } else {
                    Duration.ZERO
                }
                val publisher = SimPublisher(id, listId, pager, size, slack, zone, random)
                populate(publisher, random, stats)
                if (listIndex > 0) {
                    shared?.let { publisher.adopt(it) }
                } else {
                    shared = publisher.stories
                        .getOrNull(random.nextInt(0, maxOf(1, publisher.stories.size)))
                }
                if (publisher.slack > Duration.ZERO) stats.outOfOrder.incrementAndGet()
                pages.put(id, listId, publisher)
                store.registerList(id, listId, slack, ListCoverage(listId))
                val rules = HistoryRules(
                    pager = pager,
                    slack = slack,
                    pageSize = size,
                    zone = zone,
                    maxAgeDays = 3650
                )
                lists += SimList(listId, rules, publisher)
            }
            SimSource(id, "Source $id", host, null, lists)
        }
    }

    private fun pickPager(
        random: Random,
        source: Int,
        list: Int,
        seed: Int
    ): HistoryPager =
        when ((seed + source * 3 + list) % 8) {
            0 -> HistoryPager.Time(overlap = Duration.ofSeconds(1), hasTies = true)
            1 -> HistoryPager.Pages()
            2 -> HistoryPager.Offsets(first = 0, step = random.nextInt(2, 7))
            3 -> HistoryPager.Next
            4 -> HistoryPager.Dates(days = if (random.nextInt(4) == 0) 7 else 1)
            5 -> HistoryPager.Time(overlap = Duration.ofSeconds(1), hasTies = true)
            6 -> HistoryPager.Single
            else -> HistoryPager.Pages()
        }

    private fun populate(publisher: SimPublisher, random: Random, stats: SimStats) {
        publisher.now = base.minus(Duration.ofDays(3))
        val slackMillis = publisher.slack.toMillis()
        var at = base.minus(Duration.ofMinutes(random.nextLong(20, 180)))
        val count = random.nextInt(18, 61)
        repeat(count) { index ->
            val precision = when {
                random.nextInt(20) == 0 -> TimePrecision.DAY
                random.nextInt(9) == 0 -> TimePrecision.HOUR
                else -> TimePrecision.EXACT
            }
            val placed = when (precision) {
                TimePrecision.DAY -> at.truncatedTo(java.time.temporal.ChronoUnit.DAYS)
                TimePrecision.HOUR -> at.truncatedTo(java.time.temporal.ChronoUnit.HOURS)
                TimePrecision.EXACT -> at
            }
            val jitter = if (slackMillis > 0 && publisher.pager.canHaveSlack()) {
                Duration.ofMillis(random.nextLong(-slackMillis / 2, slackMillis / 2 + 1))
            } else {
                Duration.ZERO
            }
            val story = publisher.add(
                placed,
                listedAt = placed.plus(jitter),
                precision = precision,
                addedAt = publisher.now
            )
            if (random.nextInt(10) == 0) story.rejected = true
            if (precision != TimePrecision.EXACT) stats.rough.incrementAndGet()
            if (index > 2 && random.nextInt(4) == 0) {
                at = at.minus(Duration.ofMinutes(random.nextLong(5, 240)))
            }
        }
        if (publisher.pager is HistoryPager.Dates || publisher.pager is HistoryPager.Time ||
            publisher.pager is HistoryPager.Segments || publisher.pager is HistoryPager.Single
        ) {
            publisher.add(base.minus(Duration.ofMinutes(random.nextLong(5, 60))))
        }
        if (publisher.pager.canRepeat()) {
            publisher.repeatLastPage = random.nextInt(3) == 0
            if (publisher.repeatLastPage) stats.repeated.incrementAndGet()
        }
        publisher.emptyAnswer = if (random.nextInt(5) == 0) {
            EmptyAnswer.PLAIN_PAGE
        } else {
            EmptyAnswer.EXPLICIT_END
        }
        if (random.nextInt(3) == 0 && publisher.stories.size > 6) {
            publisher.pinnedKey = publisher.stories[random.nextInt(3, publisher.stories.size)].key
        }
        publisher.now = base
        publisher.slowRequest = if (random.nextInt(4) == 0) {
            stats.slow.incrementAndGet()
            random.nextInt(2, 5)
        } else {
            null
        }
        publisher.slowFor = Duration.ofSeconds(random.nextLong(1, 6))
        publisher.midRequest = if (random.nextInt(12) == 0) {
            random.nextInt(2, 5)
        } else {
            null
        }
    }

    private suspend fun refreshAll(
        sources: List<SimSource>,
        pages: SimPages,
        store: SimStore,
        now: Instant,
        seed: Int,
        stats: SimStats
    ) {
        for (source in sources) {
            refreshSource(source, pages, store, now, seed)
        }
        if (sources.any { it.lastOkAt == now }) {
            // The counter is used by case-level assertions, not by every seed.
            if (seed < 0) stats.joined.incrementAndGet()
        }
    }

    private suspend fun refreshSource(
        source: SimSource,
        pages: SimPages,
        store: SimStore,
        now: Instant,
        seed: Int
    ) {
        var ok = true
        val current = source.walkSource(store)
        for (list in source.lists) {
            val before = store.coverageOf(source.id, list.id) ?: ListCoverage(list.id)
            when (val result = pages.newest(current, list.id, fresh = false)) {
                is ListResult.Page -> {
                    val updated = before.recordLatest(
                        now,
                        result.items.map(::timedStory),
                        list.rules.slack,
                        result.end
                    )
                    store.save(source.id, list.id, before, updated, result.items)
                }

                is ListResult.NotModified -> {
                    val updated = before.recordNotModified(now)
                    store.save(source.id, list.id, before, updated.coverage, emptyList())
                }

                is ListResult.Failed -> ok = false
            }
        }
        if (ok) source.lastOkAt = now
        if (source.lists.any { it.publisher.midRequest != null }) {
            // A page published mid-request must never be claimed by the request before it.
            assertSourceRanges(seed, source, store)
        }
    }

    private suspend fun publishGap(
        random: Random,
        sources: List<SimSource>,
        pages: SimPages,
        store: SimStore,
        now: Instant,
        stats: SimStats
    ) {
        val source = sources.firstOrNull { source ->
            source.lists.any { it.rules.pager.canGap() }
        } ?: return
        val list = source.lists.first { it.rules.pager.canGap() }
        val publisher = list.publisher
        publisher.now = now
        val count = list.rules.pageSize * random.nextInt(2, 4)
        repeat(count) { index ->
            val at = now.minusMillis(index.toLong() * 500 + 1)
            publisher.add(at, listedAt = at, addedAt = now)
        }
        refreshSource(source, pages, store, now, 0)
        if (source.lists.size > 1) stats.multiList.incrementAndGet()
    }

    private suspend fun TestScope.load(
        seed: Int,
        session: FeedSession,
        sources: List<SimSource>,
        pages: SimPages,
        store: SimStore,
        clock: SimClock,
        limits: WalkLimits,
        gate: PipelineGate,
        changed: Boolean?,
        stats: SimStats
    ): FeedSession {
        val before = session.view
        val startedAt = testScheduler.currentTime
        val walker = LoadOlderWalker(pages, store, store, clock, limits, gate)
        val outcome = session.loadOlder(walker, store)
        val elapsed = testScheduler.currentTime - startedAt
        assertTrue("seed $seed took $elapsed ms", elapsed <= limits.total.toMillis() + 1)
        assertTrue(
            "seed $seed made ${outcome.requests} requests",
            outcome.requests <= limits.requests
        )
        assertTrue(
            "seed $seed made ${outcome.joinRequests} joining requests",
            outcome.joinRequests <= limits.joinRequests
        )
        if (changed == true) stats.changed.incrementAndGet()
        val next = outcome.session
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
        if (late.isNotEmpty()) stats.held.incrementAndGet()
        assertFalse(
            "seed $seed showed a held story",
            next.visible(store).any { it.rowId in next.view.held }
        )
        return next
    }

    private fun changedOnce(random: Random, seed: Int, store: SimStore): Boolean? {
        if (random.nextInt(9) != 0) {
            store.onChange = { _, _, _ -> null }
            return null
        }
        var fired = false
        store.onChange = { _, _, coverage ->
            if (fired) {
                null
            } else {
                fired = true
                coverage
            }
        }
        return true
    }

    private fun mutate(random: Random, sources: List<SimSource>, now: Instant) {
        for (source in sources) {
            for (list in source.lists) {
                val publisher = list.publisher
                publisher.now = now
                when (random.nextInt(8)) {
                    0 -> publishSome(random, publisher, now)

                    1 -> {
                        val count = random.nextInt(1, maxOf(2, publisher.stories.size / 4 + 1))
                        repeat(count) {
                            val story = publisher.stories.randomOrNull(random) ?: return@repeat
                            publisher.remove(story.keys, now)
                        }
                    }

                    2 -> {
                        val story = publisher.stories.randomOrNull(random) ?: continue
                        publisher.pinnedKey = story.key
                    }

                    3 -> {
                        val story = publisher.stories.filter { !it.rejected }.randomOrNull(random)
                            ?: continue
                        story.at = now.minus(Duration.ofSeconds(random.nextLong(0, 60)))
                        story.listedAt = story.at
                        story.redatedAt = now
                    }

                    4 -> {
                        publisher.pinnedKey?.let { story ->
                            publisher.stories.firstOrNull { it.key == story }?.let {
                                publisher.pinnedKey = null
                            }
                        }
                    }

                    5 -> {
                        publisher.offline = random.nextInt(3) == 0
                    }

                    6 -> {
                        val request = publisher.requests + random.nextInt(1, 4)
                        val kind = when (random.nextInt(5)) {
                            0 -> FailureKind.HTTP
                            1 -> FailureKind.NETWORK
                            2 -> FailureKind.TIMEOUT
                            3 -> FailureKind.RATE_LIMITED
                            else -> FailureKind.BOT_CHECK
                        }
                        publisher.failRequest = { number -> kind.takeIf { number == request } }
                    }

                    else -> publishSome(random, publisher, now)
                }
            }
        }
    }

    private fun publishSome(random: Random, publisher: SimPublisher, now: Instant) {
        publisher.now = now
        val count = random.nextInt(1, publisher.pageSize + 4)
        repeat(count) { index ->
            val at = now.minus(Duration.ofSeconds(index.toLong() + random.nextLong(0, 30)))
            val late = random.nextInt(8) == 0
            val actual = if (late) now.minus(Duration.ofHours(random.nextLong(2, 48))) else at
            publisher.add(actual, listedAt = actual, addedAt = now)
        }
    }

    private fun cleanup(
        random: Random,
        sources: List<SimSource>,
        store: SimStore,
        now: Instant,
        stats: SimStats
    ) {
        val rows = store.allRows().sortedByDescending { it.sortAt }
        if (rows.size < 45) return
        val cut = rows[random.nextInt(2, minOf(20, rows.size))].sortAt
        if (cut == Instant.MIN) return
        store.trim(sources.map { it.id }.toSet(), cut)
        stats.trimmed.incrementAndGet()
    }

    private suspend fun readOne(random: Random, session: FeedSession, store: SimStore) {
        val visible = session.visible(store)
        val story = visible.randomOrNull(random) ?: return
        store.markRead(story.pipelineId, story.key, base.plusSeconds(1))
    }

    private suspend fun settle(
        seed: Int,
        session: FeedSession,
        sources: List<SimSource>,
        pages: SimPages,
        store: SimStore,
        clock: SimClock,
        limits: WalkLimits,
        gate: PipelineGate,
        now: Instant,
        stats: SimStats
    ) {
        for (source in sources) {
            for (list in source.lists) {
                list.publisher.offline = false
                list.publisher.failRequest = { null }
                list.publisher.silentRequest = { false }
            }
        }
        // A reader coming back later also lets stale page places be rechecked.
        clock.advance(Duration.ofMinutes(11))
        refreshAll(sources, pages, store, clock.instant, seed, stats)
        var current = FeedSession.start(
            sources.map { it.walkSource(store) },
            FeedScreen.SOURCE,
            store,
            clock,
            hideRead = false,
            readBefore = clock.instant,
            limits = limits
        )
        var guard = 0
        var stuck = ""
        while (guard < 160) {
            val outcome = current.loadOlder(
                LoadOlderWalker(pages, store, store, clock, limits, gate),
                store
            )
            current = outcome.session
            if (guard >= 150) {
                stuck = "stop=${outcome.stop} req=${outcome.requests} " +
                    "join=${outcome.joinRequests} aside=${current.view.aside} " +
                    "horizon=${current.view.horizon} visible=${current.visible(store).size} " +
                    "coverage=" + sources.joinToString(" ") { source ->
                        source.lists.joinToString(",") { list ->
                            "${source.id}/${list.id}:" +
                                (
                                    store.coverageOf(source.id, list.id)?.ranges?.joinToString("") {
                                        "${it.oldestAt}/${it.cursor}/${it.end?.reason}"
                                    } ?: "none"
                                    )
                        }
                    }
            }
            if (outcome.stop == WalkStop.END || outcome.stop == WalkStop.NOTHING_AVAILABLE) break
            if (outcome.stop == WalkStop.BLOCKED) break
            if (outcome.requests == 0 && outcome.joinRequests == 0) break
            guard++
        }
        assertTrue("seed $seed never finished its walk: $stuck", guard < 160)
        val final = current.visible(store)
        assertView(seed, current, store, final)
        for (source in sources) {
            for (list in source.lists) {
                val coverage = store.coverageOf(source.id, list.id) ?: continue
                for (story in list.publisher.stories) {
                    if (!expected(story)) continue
                    if (story.addedAt > list.publisher.lastAnsweredAt) continue
                    if (!coverage.claims(story)) continue
                    if (store.seen(source.id, story.keys)) continue
                    val paged = list.publisher.pagedList()
                    val timed = list.publisher.timedList()
                    val pagedAt = paged.indexOfFirst { it.id == story.id }
                    val timedAt = timed.indexOfFirst { it.id == story.id }
                    val around = paged.drop(maxOf(0, pagedAt - 3)).take(7)
                        .joinToString(",") { "${it.id}@${it.listedAt}/${it.at}" }
                    val saves = store.saves.filter {
                        it.pipelineId == source.id && it.listId == list.id
                    }
                    fail(
                        "seed $seed missing ${story.id} (${story.at}, " +
                            "added ${story.addedAt}, ${story.precision}, " +
                            "redated ${story.redatedAt}) from ${list.publisher.pager} " +
                            "size=${list.publisher.pageSize} pinned=${list.publisher.pinnedKey}" +
                            " pagedAt=$pagedAt/${paged.size} timedAt=$timedAt/${timed.size}" +
                            " around=$around" +
                            " coverage=$coverage saves=$saves" +
                            " requests=${list.publisher.requestLog}" +
                            " responses=${list.publisher.responseLog}"
                    )
                }
            }
        }
        val keys = final.map { it.pipelineId to it.key }
        assertEquals("seed $seed showed duplicate stories", keys.size, keys.toSet().size)
        for (source in sources) {
            val rowKeys = store.allRows().filter { it.pipelineId == source.id }.map { it.key }
            assertEquals(
                "seed $seed made two rows for one story",
                rowKeys.size,
                rowKeys.toSet().size
            )
        }
        checkAllRanges(seed, sources, store, stats)
        stats.finishes.incrementAndGet()
    }

    private suspend fun checkSession(
        seed: Int,
        session: FeedSession,
        store: SimStore,
        sources: List<SimSource>,
        pages: SimPages,
        now: Instant
    ) {
        val visible = session.visible(store)
        assertView(seed, session, store, visible)
    }

    private suspend fun assertView(
        seed: Int,
        session: FeedSession,
        store: SimStore,
        visible: List<StoredStory>
    ) {
        val view = session.view
        assertEquals("seed $seed showed stories out of order", sorted(visible), visible)
        val expected = store.stories(session.displayIds)
            .filter { it.rowId <= view.snapshotRow }
            .filter { it.rowId !in view.held }
            .filter { it.sortAt > view.horizon }
            .filter {
                !session.hideRead || it.firstReadAt == null ||
                    !it.firstReadAt.isBefore(view.readBefore)
            }
            .sortedWith(order())
        assertEquals("seed $seed showed something the view does not allow", expected, visible)
        assertFalse("seed $seed showed a held story", visible.any { it.rowId in view.held })
    }

    /** The publisher's own full list checked against every claimed range. */
    private fun checkAllRanges(
        seed: Int,
        sources: List<SimSource>,
        store: SimStore,
        stats: SimStats
    ) {
        for (source in sources) {
            for (list in source.lists) {
                assertSourceRanges(seed, source, store)
                val coverage = store.coverageOf(source.id, list.id) ?: continue
                val top = coverage.top ?: continue
                if (top.ended) {
                    for (story in list.publisher.stories + list.publisher.removed) {
                        if (!expected(story)) continue
                        if (story.at > top.oldestAt) continue
                        val seenAt = top.end?.seenAt ?: Instant.MAX
                        if (story.addedAt > seenAt) continue
                        if (store.seen(source.id, story.keys)) continue
                        fail(
                            "seed $seed ended above unseen ${story.id} at ${story.at} " +
                                "(added ${story.addedAt}, ${story.precision}, " +
                                "deleted ${story.deletedAt})" +
                                " of ${source.id}/${list.id} coverage=$coverage" +
                                " ${list.publisher.pager} size=${list.publisher.pageSize}" +
                                " pinned=${list.publisher.pinnedKey}" +
                                " requests=${list.publisher.requestLog}" +
                                " responses=${list.publisher.responseLog}"
                        )
                    }
                }
                if (coverage.ranges.size == 1 && coverage.ranges[0].oldestAt < base) {
                    stats.gaps.set(1)
                }
            }
        }
    }

    private fun assertSourceRanges(seed: Int, source: SimSource, store: SimStore) {
        for (list in source.lists) {
            val coverage = store.coverageOf(source.id, list.id) ?: continue
            for (range in coverage.ranges) {
                for (story in list.publisher.stories + list.publisher.removed) {
                    if (!expected(story)) continue
                    if (story.addedAt > range.newestAt) continue
                    val recheck = story.redatedAt
                    if (recheck != null && recheck > range.newestAt) continue
                    if (story.at <= range.oldestAt || story.at >= range.newestAt) continue
                    if (store.seen(source.id, story.keys)) continue
                    fail(
                        "seed $seed ${source.id}/${list.id} missed ${story.id} at ${story.at} " +
                            "(added ${story.addedAt}) inside ${range.oldestAt}..${range.newestAt}" +
                            " ${list.publisher.pager} size=${list.publisher.pageSize}" +
                            " pinned=${list.publisher.pinnedKey} redated=${story.redatedAt}" +
                            " coverage=$coverage" +
                            " saves=" + store.saves
                                .filter { it.pipelineId == source.id && it.listId == list.id }
                                .joinToString { "${it.from.ranges}->${it.stored.ranges}" } +
                            " requests=${list.publisher.requestLog}" +
                            " responses=${list.publisher.responseLog}"
                    )
                }
            }
        }
    }

    private fun expected(story: SimStory): Boolean =
        !story.rejected && story.deletedAt == null && !backDated(story)

    /** Whether the coverage promises to hold this story, using the range's own edges. */
    private fun ListCoverage.claims(story: SimStory): Boolean {
        val recheck = story.redatedAt
        if (ranges.any {
                story.at > it.oldestAt && story.at < it.newestAt &&
                    (recheck == null || recheck <= it.newestAt)
            }
        ) {
            return true
        }
        val top = top ?: return false
        if (!top.ended || story.at > top.oldestAt) return false
        val seenAt = top.end?.seenAt ?: Instant.MAX
        if (recheck != null && recheck > seenAt) return false
        return story.addedAt <= seenAt
    }

    private fun backDated(story: SimStory): Boolean =
        story.at.isBefore(story.addedAt.minus(Duration.ofHours(1)))

    private fun sorted(stories: List<StoredStory>): List<StoredStory> =
        stories.sortedWith(order())

    private fun order(): Comparator<StoredStory> =
        compareByDescending<StoredStory> { it.sortAt }.thenByDescending { it.rowId }

    private fun <T> List<T>.randomOrNull(random: Random): T? =
        if (isEmpty()) null else this[random.nextInt(size)]

    private fun setting(name: String, fallback: Int): Int =
        System.getProperty(name)?.toIntOrNull() ?: fallback

    private class SimStats {
        val held = AtomicInteger()
        val gaps = AtomicInteger()
        val joined = AtomicInteger()
        val multiList = AtomicInteger()
        val outOfOrder = AtomicInteger()
        val rough = AtomicInteger()
        val slow = AtomicInteger()
        val repeated = AtomicInteger()
        val trimmed = AtomicInteger()
        val changed = AtomicInteger()
        val finishes = AtomicInteger()
    }
}

/** The walker's view of one simulated source, built from the database each time. */
private fun SimSource.walkSource(store: SimStore): WalkSource =
    WalkSource(
        id = id,
        name = name,
        host = host,
        historyKind = HistoryKind.FULL,
        joinsHome = true,
        lastOkAt = lastOkAt,
        lists = lists.map { list ->
            WalkList(list.id, list.rules, store.coverageOf(id, list.id) ?: ListCoverage(list.id))
        }
    )

private fun HistoryPager.canHaveSlack(): Boolean =
    this is HistoryPager.Pages || this is HistoryPager.Offsets || this is HistoryPager.Next

private fun HistoryPager.canRepeat(): Boolean =
    this is HistoryPager.Pages || this is HistoryPager.Offsets

private fun HistoryPager.canGap(): Boolean = canHaveSlack() || this is HistoryPager.Time
