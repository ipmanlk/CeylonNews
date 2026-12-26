package xyz.navinda.ceylonnews.ingest.timeline

import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.random.Random
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.engine.ListResult
import xyz.navinda.ceylonnews.ingest.engine.TimePrecision

/**
 * One test for each scrolling case in the plan that needs no database or screen. Every
 * case drives the real newest recorder, the real history walker and the real feed session
 * over a fake publisher whose full list is known.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TimelineCaseTest {
    private val base: Instant = Instant.parse("2026-12-26T12:00:00Z")

    /** Case 1: a source that answers has coverage and shows its stories at once. */
    @Test
    fun `case 1 a first launch has coverage as soon as a source answers`() = runTest {
        val world = World(base)
        val list = world.list(pageSize = 5)
        repeat(6) { list.story(base.minus(Duration.ofHours(it.toLong()))) }
        val page = list.join()
        assertTrue(page is ListResult.Page)
        assertEquals(5, world.store.rowCount("s1"))
        val top = list.top()
        assertEquals(base, top.newestAt)
        assertEquals(base.minus(Duration.ofHours(4)), top.oldestAt)
        assertFalse(top.ended)
        val session = world.session(listOf("s1"))
        assertEquals(base.minus(Duration.ofHours(4)), session.view.horizon)
        assertEquals(4, session.visible(world.store).size)
    }

    /** Case 2: a story that arrives above the open session's horizon is held. */
    @Test
    fun `case 2 a story arriving after the session starts is held`() = runTest {
        val world = World(base)
        val list = world.list()
        list.story(base)
        list.story(base.minus(Duration.ofHours(2)))
        list.story(base.minus(Duration.ofHours(3)))
        list.story(base.minus(Duration.ofHours(4)))
        list.join()
        val session = world.session(listOf("s1"))
        assertEquals(base.minus(Duration.ofHours(4)), session.view.horizon)

        val late = list.story(base.minus(Duration.ofHours(1)))
        world.clock.advance(Duration.ofMinutes(1))
        list.join()

        val row = requireNotNull(world.store.rowFor("s1", late.key))
        val loaded = session.loadOlder(world.walker(), world.store)
        assertTrue(row.rowId in loaded.session.view.held)
        assertFalse(loaded.session.visible(world.store).any { it.rowId == row.rowId })
    }

    /** Case 12: a story published late with an earlier time is held, then placed. */
    @Test
    fun `case 12 a late story with an earlier time is placed at its own time`() = runTest {
        val world = World(base)
        val list = world.list()
        list.story(base)
        list.story(base.minus(Duration.ofHours(2)))
        list.join()
        val session = world.session(listOf("s1"))

        val late = list.story(base.minus(Duration.ofHours(1)))
        world.clock.advance(Duration.ofMinutes(1))
        list.join()

        val row = requireNotNull(world.store.rowFor("s1", late.key))
        val loaded = session.loadOlder(world.walker(), world.store)
        assertTrue(row.rowId in loaded.session.view.held)

        val next = world.session(listOf("s1"))
        val shown = next.visible(world.store)
        val at = shown.indexOfFirst { it.rowId == row.rowId }
        assertTrue("the late story is placed in the new session", at >= 0)
        assertEquals(base.minus(Duration.ofHours(1)), shown[at].sortAt)
        assertTrue(shown[at - 1].sortAt > shown[at].sortAt)
    }

    /** Case 6: a week offline leaves a gap that scrolling closes. */
    @Test
    fun `case 6 a week without news keeps the gap until scrolling fills it`() = runTest {
        val world = World(base)
        val list = world.list(pageSize = 5)
        repeat(24) { list.story(base.minus(Duration.ofDays(12)).plus(Duration.ofHours(it * 3L))) }
        world.clock.instant = base.minus(Duration.ofDays(8))
        list.join()
        val old = list.top()
        assertEquals(base.minus(Duration.ofDays(8)), old.newestAt)

        world.clock.instant = base
        repeat(6) { list.story(base.minus(Duration.ofHours(it.toLong()))) }
        list.join()
        val ranges = list.coverage().ranges
        assertEquals(2, ranges.size)
        assertEquals(base, ranges[0].newestAt)
        assertEquals(base.minus(Duration.ofHours(4)), ranges[0].oldestAt)
        assertTrue(ranges[0].oldestAt > ranges[1].newestAt)

        val step = list.step()
        assertEquals(1, step.coverage.ranges.size)
        assertTrue(step.coverage.top!!.oldestAt <= old.oldestAt)
    }

    /** Case 7: a gap wider than one request continues from the saved page. */
    @Test
    fun `case 7 a gap wider than one page is filled across steps`() = runTest {
        val world = World(base)
        val list = world.list(pageSize = 5)
        repeat(24) { list.story(base.minus(Duration.ofDays(12)).plus(Duration.ofHours(it * 3L))) }
        world.clock.instant = base.minus(Duration.ofDays(8))
        list.join()

        world.clock.instant = base
        repeat(55) { list.story(base.minus(Duration.ofHours(it.toLong()))) }
        list.join()
        assertEquals(2, list.coverage().ranges.size)

        val first = list.step()
        assertEquals(2, first.coverage.ranges.size)
        assertTrue(
            "the first step cannot reach the old range",
            first.coverage.top!!.oldestAt > base.minus(Duration.ofHours(49))
        )
        val done = list.walk()
        assertEquals(1, done.coverage.ranges.size)
    }

    /** Case 22: a source switched on later is joined and extended. */
    @Test
    fun `case 22 a source switched on later is joined and extended`() = runTest {
        val world = World(base)
        val first = world.list(sourceId = "s1")
        repeat(10) { first.story(base.minus(Duration.ofHours(it.toLong()))) }
        first.join()
        world.session(listOf("s1"))

        val added = world.list(sourceId = "s2")
        repeat(20) { added.story(base.minus(Duration.ofHours(it.toLong()))) }
        added.join()
        val shallow = added.top()
        assertEquals(base.minus(Duration.ofHours(4)), shallow.oldestAt)

        val session = world.session(listOf("s1", "s2"))
        assertTrue(session.sources.any { it.id == "s2" })
        val loaded = session.loadOlder(world.walker(), world.store)
        assertTrue(loaded.requests + loaded.joinRequests > 0)
        val now = world.coverageOf("s2", "main").top!!
        assertTrue(now.oldestAt < shallow.oldestAt)
    }

    /** Case 23: a new session reuses the coverage the old one saved. */
    @Test
    fun `case 23 a new session reuses the saved coverage`() = runTest {
        val world = World(base)
        val list = world.list()
        repeat(20) { list.story(base.minus(Duration.ofHours(it.toLong()))) }
        list.join()
        list.walk()
        val coverage = list.coverage()
        val requests = list.publisher.requests

        val session = world.session(listOf("s1"))
        assertEquals(coverage, session.sources.single().lists.single().coverage)
        assertEquals(requests, list.publisher.requests)
        assertFalse(session.view.aside.containsKey("s1"))
    }

    /** Case 25: the same story in two lists is one stored story. */
    @Test
    fun `case 25 a story listed in two lists is stored once`() = runTest {
        val world = World(base)
        val news = world.list(listId = "news")
        val sport = world.list(listId = "sport")
        val shared = news.story(base.minus(Duration.ofHours(1)), keys = listOf("shared-story"))
        sport.publisher.adopt(shared)
        news.join()
        sport.join()
        assertEquals(1, world.store.rowCount("s1"))
        assertTrue(world.store.seen("s1", listOf("shared-story")))
    }

    /** Case 26: the same address from two publishers stays two stories. */
    @Test
    fun `case 26 two publishers never merge their stories`() = runTest {
        val world = World(base)
        val first = world.list(sourceId = "s1")
        val second = world.list(sourceId = "s2")
        first.story(base, keys = listOf("same-address"))
        second.story(base, keys = listOf("same-address"))
        first.join()
        second.join()
        assertEquals(1, world.store.rowCount("s1"))
        assertEquals(1, world.store.rowCount("s2"))
        assertTrue(world.store.keysOf("s1").contains("same-address"))
        assertTrue(world.store.keysOf("s2").contains("same-address"))
    }

    /** Case 29: a walk killed mid-way keeps the pages it completed. */
    @Test
    fun `case 29 a walk killed mid-way keeps its completed pages`() = runTest {
        val world = World(base)
        val list = world.list(pageSize = 5)
        repeat(60) { list.story(base.minus(Duration.ofHours(it.toLong() + 1))) }
        list.join()
        val first = list.step(budget = 3)
        assertTrue(first.coverage.top!!.oldestAt < base.minus(Duration.ofHours(4)))
        assertTrue(world.store.rowCount("s1") > 5)

        val next = list.step()
        assertTrue(next.coverage.top!!.oldestAt < first.coverage.top!!.oldestAt)
        assertEquals(1, next.coverage.ranges.size)
    }

    /** Case 35: a blocked connection explains itself, then resumes. */
    @Test
    fun `case 35 a blocked connection keeps saved stories and resumes`() = runTest {
        val world = World(base)
        val list = world.list()
        repeat(8) { list.story(base.minus(Duration.ofHours(it.toLong()))) }
        list.join()
        val session = world.session(listOf("s1"))

        val blocked = session.loadOlder(
            world.walker(),
            world.store,
            network = NetworkState.MOBILE_DATA_OFF
        )
        assertEquals(NetworkState.MOBILE_DATA_OFF, (blocked.footer as FooterState.Blocked).network)
        assertEquals(0, blocked.requests)
        assertTrue(blocked.session.visible(world.store).isNotEmpty())

        val back = blocked.session.reconnect(deepestSeenAt = null).session
        val resumed = back.loadOlder(world.walker(), world.store)
        assertTrue(resumed.requests + resumed.joinRequests > 0)
    }

    /** Case 39: a saved story below the coverage stays hidden until the horizon passes. */
    @Test
    fun `case 39 an old saved story never moves the cursor`() = runTest {
        val world = World(base)
        val list = world.list()
        repeat(15) { list.story(base.minus(Duration.ofHours(it.toLong()))) }
        list.join()
        world.store.add("s1", "saved-old", base.minus(Duration.ofHours(6)))

        val session = world.session(listOf("s1"))
        assertFalse(session.visible(world.store).any { it.key == "saved-old" })
        assertNull(list.top().cursor)
        val loaded = session.loadOlder(world.walker(), world.store)
        assertTrue(loaded.session.visible(world.store).any { it.key == "saved-old" })
        assertNotNull(list.top().cursor)
    }

    /** Case 42: cleanup clears an ended mark, so scrolling loads the trimmed stories again. */
    @Test
    fun `case 42 a trimmed ended list loads its stories again`() = runTest {
        val world = World(base)
        val list = world.list(pageSize = 5)
        repeat(5) { list.story(base.minus(Duration.ofHours(it.toLong()))) }
        list.join()
        val ended = list.walk()
        assertTrue(ended.coverage.top!!.ended)

        world.store.trim(setOf("s1"), base.minus(Duration.ofHours(2)))
        assertNull(list.top().end)

        val again = list.walk()
        assertEquals(5, world.store.rowCount("s1"))
        assertTrue(again.coverage.top!!.oldestAt <= base.minus(Duration.ofHours(4)))
    }

    /** Case 45: a range ended long ago is joined again and its gap is filled. */
    @Test
    fun `case 45 a stale ended list is joined again and its gap filled`() = runTest {
        val world = World(base)
        val list = world.list(pageSize = 5)
        repeat(5) { list.story(base.minus(Duration.ofDays(8)).plus(Duration.ofHours(it.toLong()))) }
        world.clock.instant = base.minus(Duration.ofDays(8)).plus(Duration.ofHours(5))
        list.join()
        assertTrue(list.walk().coverage.top!!.ended)

        world.clock.instant = base
        repeat(8) { list.story(base.minus(Duration.ofHours(it.toLong() + 1))) }
        val session = world.session(listOf("s1"))
        assertTrue(session.view.aside["s1"] == AsideReason.NOT_COVERED)

        list.join()
        assertEquals(2, list.coverage().ranges.size)
        val filled = session.loadOlder(world.walker(), world.store)
        assertEquals(1, list.coverage().ranges.size)
        assertTrue(filled.requests + filled.joinRequests > 0)
    }

    /** Case 47: a short page still proves its stories and does not stand for the end. */
    @Test
    fun `case 47 a page shorter than the page size is read to its last story`() = runTest {
        val world = World(base)
        val list = world.list(pageSize = 5)
        repeat(8) { list.story(base.minus(Duration.ofHours(it.toLong() + 1))) }
        list.join()
        val done = list.walk()
        assertEquals(8, world.store.rowCount("s1"))
        assertEquals(base.minus(Duration.ofHours(8)), done.coverage.top!!.oldestAt)
        assertTrue(done.status is StepStatus.Ended)
    }

    /** Case 53: offline with one stored story shows it. */
    @Test
    fun `case 53 offline with one stored story shows it`() = runTest {
        val world = World(base)
        val list = world.list()
        list.story(base)
        list.join()
        val session = world.session(listOf("s1"))
        val offline = session.loadOlder(world.walker(), world.store, network = NetworkState.OFFLINE)
        assertEquals(1, offline.session.visible(world.store).size)
        assertTrue(offline.footer is FooterState.Blocked)
    }
}

/** A publisher, its store and its walk rules, all sharing one clock. */
private class World(private val base: Instant) {
    val clock = SimClock(base)
    val store = SimStore()
    private val zone: ZoneId = ZoneOffset.UTC
    private val publishers = mutableMapOf<Pair<String, String>, SimPublisher>()
    private val rules = mutableMapOf<Pair<String, String>, HistoryRules>()
    private val slacks = mutableMapOf<Pair<String, String>, Duration>()
    val pages = SimPages(clock, publishers)

    fun list(
        sourceId: String = "s1",
        listId: String = "main",
        pager: HistoryPager = HistoryPager.Pages(),
        pageSize: Int = 5,
        slack: Duration = Duration.ZERO
    ): ListFixture {
        val publisher = SimPublisher(sourceId, listId, pager, pageSize, slack, zone, Random(3))
        publishers[sourceId to listId] = publisher
        rules[sourceId to listId] =
            HistoryRules(pager, slack, maxAgeDays = 365, pageSize = pageSize, zone = zone)
        slacks[sourceId to listId] = slack
        store.registerList(sourceId, listId, slack, ListCoverage(listId))
        return ListFixture(this, sourceId, listId, publisher)
    }

    fun coverageOf(sourceId: String, listId: String): ListCoverage =
        requireNotNull(store.coverageOf(sourceId, listId)) { "no coverage for $sourceId/$listId" }

    fun source(sourceId: String, lastOkAt: Instant? = clock.instant): WalkSource =
        WalkSource(
            id = sourceId,
            name = sourceId,
            host = "host-$sourceId",
            historyKind = HistoryKind.FULL,
            joinsHome = true,
            lastOkAt = lastOkAt,
            lists = rules.keys
                .filter { it.first == sourceId }
                .map { key ->
                    WalkList(key.second, rules.getValue(key), coverageOf(key.first, key.second))
                }
        )

    suspend fun join(fixture: ListFixture): ListResult {
        val from = coverageOf(fixture.sourceId, fixture.listId)
        val startedAt = clock.instant
        val result = pages.newest(source(fixture.sourceId), fixture.listId, fresh = false)
        if (result is ListResult.Page) {
            val updated = from.recordLatest(
                startedAt,
                result.items.map(::timedStory),
                slacks.getValue(fixture.sourceId to fixture.listId),
                result.end
            )
            store.save(fixture.sourceId, fixture.listId, from, updated, result.items)
        }
        return result
    }

    suspend fun step(fixture: ListFixture, budget: Int = HISTORY_REQUEST_LIMIT): HistoryStep {
        val from = coverageOf(fixture.sourceId, fixture.listId)
        val step = recordHistory(
            from,
            rules.getValue(fixture.sourceId to fixture.listId),
            clock.instant,
            0,
            budget
        ) { cursor ->
            pages.history(source(fixture.sourceId), fixture.listId, cursor)
        }
        store.save(fixture.sourceId, fixture.listId, from, step.coverage, step.items)
        return step
    }

    fun walker(limits: WalkLimits = simulatorLimits()): LoadOlderWalker =
        LoadOlderWalker(pages, store, store, clock, limits, PipelineGate())

    suspend fun session(
        ids: List<String>,
        screen: FeedScreen = FeedScreen.SOURCE,
        hideRead: Boolean = false,
        limits: WalkLimits = simulatorLimits()
    ): FeedSession = FeedSession.start(
        ids.map { source(it) },
        screen,
        store,
        clock,
        hideRead,
        clock.instant,
        limits
    )
}

/** One list of a simulated source and the publisher behind it. */
private class ListFixture(
    private val world: World,
    val sourceId: String,
    val listId: String,
    val publisher: SimPublisher
) {
    fun story(
        at: Instant,
        listedAt: Instant = at,
        precision: TimePrecision = TimePrecision.EXACT,
        keys: List<String>? = null
    ): SimStory = publisher.add(at, listedAt = listedAt, precision = precision, keys = keys)

    fun coverage(): ListCoverage = world.coverageOf(sourceId, listId)

    fun top(): CoverageRange = requireNotNull(coverage().top) { "no covered range" }

    suspend fun join(): ListResult = world.join(this)

    suspend fun step(budget: Int = HISTORY_REQUEST_LIMIT): HistoryStep = world.step(this, budget)

    suspend fun walk(max: Int = 40, budget: Int = HISTORY_REQUEST_LIMIT): HistoryStep {
        var last = step(budget)
        var count = 1
        while (count < max && last.status is StepStatus.More) {
            last = step(budget)
            count++
        }
        return last
    }
}
