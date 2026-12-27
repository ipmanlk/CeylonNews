package xyz.navinda.ceylonnews.ingest.timeline

import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.random.Random
import xyz.navinda.ceylonnews.ingest.engine.ListResult
import xyz.navinda.ceylonnews.ingest.engine.TimePrecision

/** A publisher, its store and its walk rules, all sharing one clock. */
internal class World(private val base: Instant) {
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
internal class ListFixture(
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
