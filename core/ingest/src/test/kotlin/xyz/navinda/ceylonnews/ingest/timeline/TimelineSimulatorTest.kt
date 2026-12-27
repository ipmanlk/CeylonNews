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
                    "trimmed=${stats.trimmed.get()}, changed=${stats.changed.get()}, " +
                    "absences=${stats.absences.get()}, segments=${stats.segments.get()}, " +
                    "coversNone=${stats.coversNone.get()}, coversSome=${stats.coversSome.get()}, " +
                    "coversAll=${stats.coversAll.get()}, stale=${stats.staleRefresh.get()}, " +
                    "mid=${stats.midPublish.get()}"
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
        assertTrue("no seed had an absence with several new pages", stats.absences.get() > 0)
        assertTrue("no seed had a sitemap list", stats.segments.get() > 0)
        assertTrue("no latest covered nothing", stats.coversNone.get() > 0)
        assertTrue("no latest covered some lists", stats.coversSome.get() > 0)
        assertTrue("no latest covered every list", stats.coversAll.get() > 0)
        assertTrue("no latest left a list behind", stats.staleRefresh.get() > 0)
        assertTrue("no story arrived during a request", stats.midPublish.get() > 0)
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
        // A request takes real time, so a page published while one is open lands after
        // its start. The walker must judge the page by the time before the request.
        pages.requestTime = Duration.ofMillis(random.nextLong(250, 900))
        fun now(): Instant = clock.instant
        val sources = buildSources(random, pages, store, seed, stats)
        refreshAll(sources, pages, store, clock, seed, stats)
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
            val action = random.nextInt(100)
            when (action) {
                in 0 until 32 -> {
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
                    checkMid(seed, sources, store, pages)
                }

                in 32 until 48 -> {
                    mutate(random, sources, now())
                    refreshAll(sources, pages, store, clock, seed, stats)
                    assertEquals(
                        "seed $seed changed the visible list by a refresh",
                        visible,
                        session.visible(store)
                    )
                }

                in 48 until 56 -> {
                    // A reader is away for days while a source publishes several pages.
                    absence(random, sources, pages, store, clock, seed, stats)
                }

                in 56 until 64 -> mutate(random, sources, now())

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
            checkMid(seed, sources, store, pages)
            checkSession(seed, session, store, sources, pages, now())
            assertTrue("seed $seed went below the snapshot", visible.size <= store.allRows().size)
        }
        settle(seed, random, session, sources, pages, store, clock, limits, gate, now(), stats)
        stats.midPublish.addAndGet(pages.midPublishes())
    }

    /** A story published after a page was read must never be claimed by that page. */
    private fun checkMid(
        seed: Int,
        sources: List<SimSource>,
        store: SimStore,
        pages: SimPages
    ) {
        if (pages.midSinceCheck == 0) return
        for (source in sources) assertSourceRanges(seed, source, store)
        pages.midSinceCheck = 0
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
            // Some sources have every list in the order a home feed uses, so their
            // latest feed may cover all of them.
            val flat = (seed + sourceIndex) % 5 == 0
            val lists = mutableListOf<SimList>()
            var shared: SimStory? = null
            for (listIndex in 0 until listCount) {
                val listId = "list$listIndex"
                val pager = pickPager(random, sourceIndex, listIndex, seed)
                val size = when (pager) {
                    is HistoryPager.Offsets -> pager.step
                    else -> random.nextInt(2, 7)
                }
                val slack = if (!flat && pager.canHaveSlack() && random.nextInt(3) == 0) {
                    Duration.ofMinutes(random.nextLong(5, 120))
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
            val latest = buildLatest(id, lists, random, stats)
            pages.putLatest(latest)
            SimSource(id, "Source $id", host, null, lists, latest)
        }
    }

    /**
     * A source's latest feed covers none, some or every list. Only lists in the order the
     * feed uses can be covered, because a covered page must be that list's newest page.
     */
    private fun buildLatest(
        sourceId: String,
        lists: List<SimList>,
        random: Random,
        stats: SimStats
    ): SimLatest {
        val eligible = lists.filter { it.publisher.slack == Duration.ZERO }
        val covers = when {
            eligible.isEmpty() -> emptySet()

            random.nextInt(3) == 0 -> emptySet()

            random.nextInt(2) == 0 -> eligible.map { it.id }.toSet()

            else -> eligible.map { it.id }
                .shuffled(random)
                .take(random.nextInt(1, eligible.size + 1))
                .toSet()
        }
        if (covers.isEmpty()) {
            stats.coversNone.incrementAndGet()
        } else if (covers.size == lists.size) {
            stats.coversAll.incrementAndGet()
        } else {
            stats.coversSome.incrementAndGet()
        }
        val latest = SimLatest(
            sourceId,
            lists.map { it.publisher },
            covers,
            random.nextInt(3, 7),
            random
        )
        latest.midChance = if (random.nextInt(4) == 0) random.nextInt(3, 8) else 0
        return latest
    }

    private fun pickPager(
        random: Random,
        source: Int,
        list: Int,
        seed: Int
    ): HistoryPager =
        when ((seed + source * 3 + list) % 9) {
            0 -> HistoryPager.Time(overlap = Duration.ofSeconds(1), hasTies = true)
            1 -> HistoryPager.Pages()
            2 -> HistoryPager.Offsets(first = 0, step = random.nextInt(2, 7))
            3 -> HistoryPager.Next
            4 -> HistoryPager.Dates(days = if (random.nextInt(4) == 0) 7 else 1)
            5 -> HistoryPager.Segments
            6 -> HistoryPager.Time(overlap = Duration.ofSeconds(1), hasTies = true)
            7 -> HistoryPager.Single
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
        if (publisher.pager is HistoryPager.Segments) {
            stats.segments.incrementAndGet()
            repeat(2) {
                val index = random.nextInt(3, publisher.stories.size)
                publisher.stories[index].unfilled = true
            }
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
        // Newest pages and joins are the requests a reader sees while a story lands.
        publisher.midChance = if (random.nextInt(3) == 0) random.nextInt(3, 8) else 0
    }

    private suspend fun refreshAll(
        sources: List<SimSource>,
        pages: SimPages,
        store: SimStore,
        clock: SimClock,
        seed: Int,
        stats: SimStats
    ) {
        for (source in sources) {
            refreshSource(source, pages, store, clock, seed, stats)
        }
    }

    /**
     * Records one latest answer for a source. The request start is the moment the feed
     * judges the page by, even when a story lands before the request finishes. Lists the
     * feed does not cover keep their old coverage while the source's refresh mark moves,
     * which is what makes them stale and forces a join.
     */
    private suspend fun refreshSource(
        source: SimSource,
        pages: SimPages,
        store: SimStore,
        clock: SimClock,
        seed: Int,
        stats: SimStats
    ) {
        val startedAt = clock.instant
        val midBefore =
            source.latest.midPublished + source.lists.sumOf { it.publisher.midPublished }
        when (val result = pages.latest(source.id)) {
            is ListResult.Page -> {
                store.storeItems(source.id, result.items)
                for (list in source.lists) {
                    if (!source.latest.carries(list.id)) continue
                    val before = store.coverageOf(source.id, list.id) ?: ListCoverage(list.id)
                    val items = result.items.filter { item ->
                        list.publisher.stories.any { story -> story.key == item.url }
                    }
                    val updated = before.recordLatest(
                        startedAt,
                        items.map(::timedStory),
                        list.rules.slack,
                        result.end
                    )
                    store.save(source.id, list.id, before, updated, items)
                }
                source.lastOkAt = startedAt
                val left = source.lists.count { list -> !source.latest.carries(list.id) }
                if (left > 0) stats.staleRefresh.addAndGet(left)
            }

            is ListResult.NotModified -> {
                for (list in source.lists) {
                    if (!source.latest.carries(list.id)) continue
                    val before = store.coverageOf(source.id, list.id) ?: continue
                    val updated = before.recordNotModified(startedAt)
                    store.save(source.id, list.id, before, updated.coverage, emptyList())
                }
                source.lastOkAt = startedAt
            }

            is ListResult.Missing -> Unit

            is ListResult.Failed -> Unit
        }
        val midAfter = source.latest.midPublished + source.lists.sumOf { it.publisher.midPublished }
        if (midAfter > midBefore) assertSourceRanges(seed, source, store)
    }

    /** Days away from a source that published several pages of stories in that time. */
    private suspend fun absence(
        random: Random,
        sources: List<SimSource>,
        pages: SimPages,
        store: SimStore,
        clock: SimClock,
        seed: Int,
        stats: SimStats
    ) {
        val source = sources.randomOrNull(random) ?: return
        val before = clock.instant
        clock.advance(Duration.ofDays(random.nextLong(1, 5)))
        val now = clock.instant
        for (list in source.lists) {
            if (random.nextInt(6) == 0) continue
            val publisher = list.publisher
            publisher.now = now
            val count = list.rules.pageSize * random.nextInt(2, 5) +
                random.nextInt(0, list.rules.pageSize)
            val span = Duration.between(before, now).toMillis()
            repeat(count) { index ->
                val offset = span * (count - index).toDouble() / (count + 1)
                val at = before.plusMillis(offset.toLong() + 1)
                publisher.add(at, listedAt = at, addedAt = now)
            }
        }
        stats.absences.incrementAndGet()
        refreshSource(source, pages, store, clock, seed, stats)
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
            when (random.nextInt(10)) {
                0 -> source.latest.offline = true

                1 -> {
                    val request = source.latest.requests + random.nextInt(1, 4)
                    val kind = when (random.nextInt(4)) {
                        0 -> FailureKind.HTTP
                        1 -> FailureKind.NETWORK
                        2 -> FailureKind.TIMEOUT
                        else -> FailureKind.RATE_LIMITED
                    }
                    source.latest.failRequest = { number -> kind.takeIf { number == request } }
                }

                else -> {
                    source.latest.offline = false
                    source.latest.failRequest = { null }
                }
            }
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
                        // The same story can be listed by several lists; a publisher that
                        // moves its date moves it on every list, or the feeds disagree.
                        val at = now.minus(Duration.ofSeconds(random.nextLong(0, 60)))
                        for (list in source.lists) {
                            val copy = list.publisher.stories
                                .firstOrNull { it.key == story.key } ?: continue
                            copy.at = at
                            copy.listedAt = at
                            copy.redatedAt = now
                            list.publisher.reopen(copy)
                        }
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
            // A sitemap lists a story at the date its file was written, so it never
            // publishes a late story with an old date.
            val late = publisher.pager !is HistoryPager.Segments && random.nextInt(8) == 0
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
        store.trim(sources.map { it.id }.toSet(), cut, now)
        stats.trimmed.incrementAndGet()
    }

    private suspend fun readOne(random: Random, session: FeedSession, store: SimStore) {
        val visible = session.visible(store)
        val story = visible.randomOrNull(random) ?: return
        store.markRead(story.pipelineId, story.key, base.plusSeconds(1))
    }

    private suspend fun settle(
        seed: Int,
        random: Random,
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
            source.latest.offline = false
            source.latest.failRequest = { null }
            source.latest.silentRequest = { false }
            for (list in source.lists) {
                list.publisher.offline = false
                list.publisher.failRequest = { null }
                list.publisher.silentRequest = { false }
            }
        }
        // A reader coming back later also lets stale page places be rechecked.
        clock.advance(Duration.ofMinutes(11))
        refreshAll(sources, pages, store, clock, seed, stats)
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
            checkMid(seed, sources, store, pages)
            // Cleanup also runs between the steps of one reader's walk.
            cleanupBetweenSteps(random, sources, store, clock.instant, stats)
            checkSession(seed, current, store, sources, pages, clock.instant)
            if (outcome.stop == WalkStop.END || outcome.stop == WalkStop.NOTHING_AVAILABLE) break
            if (outcome.stop == WalkStop.BLOCKED) break
            if (outcome.requests == 0 && outcome.joinRequests == 0) break
            guard++
        }
        assertTrue("seed $seed never finished its walk: $stuck", guard < 160)
        val final = current.visible(store)
        assertView(seed, current, store, final)
        checkAboveHorizon(seed, sources, store, clock, limits)
        for (source in sources) {
            for (list in source.lists) {
                val coverage = store.coverageOf(source.id, list.id) ?: continue
                for (story in list.publisher.stories) {
                    if (!expected(story)) continue
                    if (story.addedAt > list.publisher.lastAnsweredAt) continue
                    if (!coverage.claims(story)) continue
                    val top = coverage.top ?: continue
                    if (deletedBehindDateEnd(story, top, store)) continue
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

    /**
     * After the walk has gone as far as it will, nothing newer than the horizon it
     * reached may be missing. A source whose latest never covered a list keeps its old
     * range; without this check its new stories can go missing while the range itself
     * still claims to be complete.
     */
    private suspend fun checkAboveHorizon(
        seed: Int,
        sources: List<SimSource>,
        store: SimStore,
        clock: SimClock,
        limits: WalkLimits
    ) {
        val fresh = FeedSession.start(
            sources.map { it.walkSource(store) },
            FeedScreen.SOURCE,
            store,
            clock,
            hideRead = false,
            readBefore = clock.instant,
            limits = limits
        )
        val at = fresh.view.horizon
        for (source in sources) {
            // A source set aside is named to the reader until it catches up.
            if (source.id in fresh.view.aside) continue
            for (list in source.lists) {
                // A story newer than the source's last latest answer is waiting for the
                // next refresh, not for this walk; only answered stories are checked.
                val answered = source.latest.lastAnsweredAt
                for (story in list.publisher.stories) {
                    if (!expected(story)) continue
                    if (story.at > clock.instant) continue
                    if (story.addedAt > answered) continue
                    val redated = story.redatedAt
                    if (redated != null && redated > answered) continue
                    if (story.at <= at) continue
                    if (story.at <= store.lastCut) continue
                    if (store.seen(source.id, story.keys)) continue
                    fail(
                        "seed $seed missing ${story.id} at ${story.at} above the " +
                            "horizon $at (added ${story.addedAt}, " +
                            "redated ${story.redatedAt}) of ${source.id}/${list.id}" +
                            " ${list.publisher.pager} size=${list.publisher.pageSize}" +
                            " covers=${source.latest.covers} lastOk=${source.lastOkAt}" +
                            " coverage=${store.coverageOf(source.id, list.id)}" +
                            " requests=${list.publisher.requestLog}" +
                            " responses=${list.publisher.responseLog}" +
                            " latest=${source.latest.requestLog} " +
                            source.latest.responseLog
                    )
                }
            }
        }
    }

    /** Cleanup between two steps of one walk. */
    private fun cleanupBetweenSteps(
        random: Random,
        sources: List<SimSource>,
        store: SimStore,
        now: Instant,
        stats: SimStats
    ) {
        val rows = store.allRows().sortedByDescending { it.sortAt }
        if (rows.size < 45) return
        if (random.nextInt(2) != 0) return
        val cut = rows[random.nextInt(2, minOf(20, rows.size))].sortAt
        if (cut == Instant.MIN) return
        store.trim(sources.map { it.id }.toSet(), cut, now)
        stats.trimmed.incrementAndGet()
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
                        if (deletedBehindDateEnd(story, top, store)) continue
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

    /**
     * A daily date walk ends after fourteen empty days, so an end recorded after cleanup
     * can sit above stories cleanup deleted earlier. Those stories are not required again.
     * A date end kept across cleanup still carries its old seen time and stays required.
     */
    private fun deletedBehindDateEnd(
        story: SimStory,
        top: CoverageRange,
        store: SimStore
    ): Boolean {
        if (top.end?.reason != EndReason.DATE_ENDED) return false
        if (story.at > store.lastCut) return false
        val seenAt = top.end.seenAt
        return seenAt >= store.lastTrimAt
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
        val absences = AtomicInteger()
        val segments = AtomicInteger()
        val coversNone = AtomicInteger()
        val coversSome = AtomicInteger()
        val coversAll = AtomicInteger()
        val staleRefresh = AtomicInteger()
        val midPublish = AtomicInteger()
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
