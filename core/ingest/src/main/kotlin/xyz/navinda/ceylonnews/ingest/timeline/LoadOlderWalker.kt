package xyz.navinda.ceylonnews.ingest.timeline

import java.time.Instant
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import xyz.navinda.ceylonnews.ingest.engine.ListResult

/**
 * Walks older pages until the reader has enough unread stories or a limit stops it.
 * Joining and catching up set-aside sources have their own request budget and never
 * take part in the horizon until their frontier reaches it.
 */
class LoadOlderWalker(
    private val pages: WalkPages,
    private val saver: WalkSaver,
    private val stories: StoredStories,
    private val clock: WalkClock,
    private val limits: WalkLimits = WalkLimits(),
    private val gate: PipelineGate = PipelineGate.shared
) {
    suspend fun loadOlder(request: WalkRequest): WalkOutcome {
        val run = WalkRun(request, pages, saver, stories, clock, limits, gate)
        if (request.network != NetworkState.READY) {
            run.blocked()
            return run.finish()
        }
        if (request.session.held.size >= limits.maxHeld) {
            run.stopped(WalkStop.HELD_LIMIT)
            return run.finish()
        }
        val completed = withTimeoutOrNull(limits.total.toMillis()) { run.walk() }
        if (completed == null && run.stop == null) run.stopped(WalkStop.TIME_LIMIT)
        return run.finish()
    }
}

/** One walk's mutable coverage, aside marks and request counts. */
internal class WalkRun(
    internal val request: WalkRequest,
    internal val pages: WalkPages,
    internal val saver: WalkSaver,
    private val stories: StoredStories,
    private val clock: WalkClock,
    internal val limits: WalkLimits,
    internal val gate: PipelineGate
) {
    internal val eligible: List<MutableSource>
    internal val all: List<MutableSource>
    internal val aside = request.session.aside.toMutableMap()
    internal val attempted = mutableSetOf<String>()
    internal val state = Mutex()

    /** Sources that were out of date and must record a newest page before rejoining. */
    internal val outOfDate = aside.filterValues { it == AsideReason.OUT_OF_DATE }.keys.toSet()
    internal val refreshed = mutableSetOf<Pair<String, String>>()
    private val displayIds = request.sources.map { it.id }.toSet()
    internal val horizon = request.session.horizon
    internal var mainRequests = 0
    internal var joinRequests = 0
    internal var stop: WalkStop? = null

    init {
        all = request.sources.map(::MutableSource)
        val byId = all.associateBy { it.id }
        eligible = all.filter { it.source.takesPart(request.screen) }
        aside.keys.retainAll(eligible.map { it.id }.toSet())
        for ((id, reason) in aside.toList()) {
            if (reason == AsideReason.OUT_OF_DATE) continue
            val source = byId[id] ?: continue
            if (atOrBelow(source.frontier(), horizon)) aside.remove(id)
        }
    }

    suspend fun blocked() {
        state.withLock {
            for (source in eligible) aside[source.id] = AsideReason.BLOCKED
            stop = WalkStop.BLOCKED
        }
    }

    suspend fun stopped(reason: WalkStop) {
        state.withLock { stop = reason }
    }

    suspend fun walk() {
        joinUncovered()
        catchUpAside()
        rounds()
    }

    private suspend fun joinUncovered() {
        while (true) {
            val remaining = limits.joinRequests - joinRequests
            if (remaining <= 0) return
            val refreshedNow = state.withLock { refreshed.toSet() }
            val candidate = eligible
                .filter { it.id in aside && it.id !in attempted }
                .mapNotNull { source ->
                    val list = source.lists.firstOrNull { joinable(source, it, refreshedNow) }
                    if (list == null) null else source to list
                }
            if (candidate.isEmpty()) return
            val batch = distinctHosts(
                candidate.map { it.first },
                minOf(limits.parallel, remaining)
            ).mapNotNull { source -> candidate.firstOrNull { it.first.id == source.id } }
            if (batch.isEmpty()) return
            coroutineScope {
                batch.map { (source, list) -> async { joinOne(source, list.id) } }.awaitAll()
            }
            if (stop != null) return
        }
    }

    /** A list is joined when it has no current range, or when its source is out of date. */
    private fun joinable(
        source: MutableSource,
        list: WalkList,
        refreshedNow: Set<Pair<String, String>>
    ): Boolean =
        if (source.id in outOfDate) {
            (source.id to list.id) !in refreshedNow
        } else {
            list.frontier(source.source.lastOkAt) == Frontier.Uncovered
        }

    /** Remembers that this walk recorded the list's newest page. */
    private suspend fun markRefreshed(sourceId: String, listId: String) {
        state.withLock { refreshed += sourceId to listId }
    }

    private suspend fun joinOne(source: MutableSource, listId: String) = gate.step(source.id) {
        refreshLists(source)
        val list = source.lists.firstOrNull { it.id == listId } ?: return@step
        val startedAt = clock.now()
        var result = newestPage(source.asSource(), listId, fresh = false)
        if (result is ListResult.NotModified && list.coverage.top == null) {
            val left = state.withLock { limits.joinRequests - joinRequests }
            if (left > 0) result = newestPage(source.asSource(), listId, fresh = true)
        }
        when (result) {
            is ListResult.NotModified -> {
                if (list.coverage.top == null) {
                    fail(source, AsideReason.NOT_COVERED)
                    return@step
                }
                val updated = list.coverage.recordNotModified(startedAt).coverage
                apply(source, listId, list.coverage, updated, emptyList())
                markRefreshed(source.id, listId)
            }

            is ListResult.Page -> {
                if (result.period != null && result.items.isEmpty()) {
                    fail(source, AsideReason.FAILED)
                    return@step
                }
                val updated = result.period?.let { period ->
                    list.coverage.recordPeriod(period, startedAt)
                } ?: list.coverage.recordLatest(
                    startedAt,
                    result.items.map(::timedStory),
                    list.rules.slack,
                    result.end
                )
                apply(source, listId, list.coverage, updated, result.items)
                markRefreshed(source.id, listId)
                if (list.copy(coverage = updated).frontier(source.source.lastOkAt) ==
                    Frontier.Uncovered
                ) {
                    fail(source, AsideReason.NOT_COVERED)
                    return@step
                }
            }

            is ListResult.Failed -> {
                fail(source, reasonFor(result))
                return@step
            }

            is ListResult.Missing -> {
                fail(source, AsideReason.FAILED)
                return@step
            }
        }
        rejoinIfCaughtUp(source)
    }

    private suspend fun refreshLists(source: MutableSource) {
        for (list in source.lists.map { it.id }) readCoverage(source, list)
    }

    private suspend fun catchUpAside() {
        var rounds = 0
        while (stop == null && rounds < limits.catchUpRounds) {
            val remaining = limits.joinRequests - joinRequests
            if (remaining <= 0) return
            val candidates = eligible
                .filter { it.id in aside && it.id !in attempted }
                .filter { source ->
                    source.lists.none {
                        it.frontier(source.source.lastOkAt) == Frontier.Uncovered
                    } && source.frontier().isAhead(horizon)
                }
                .sortedByDescending { (it.frontier() as Frontier.At).at }
            if (candidates.isEmpty()) return
            val batch = distinctHosts(candidates, minOf(limits.parallel, remaining))
            val pool = budgets(remaining, batch.size)
            coroutineScope {
                batch.mapIndexed { index, source ->
                    async { historyStep(source, pool[index], joining = true) }
                }.awaitAll()
            }
            rounds++
        }
    }

    private suspend fun rounds() {
        var rounds = 0
        while (stop == null && rounds < limits.rounds) {
            val active = eligible.filter { it.id !in aside }
            if (active.isEmpty()) {
                stop = if (eligible.all { it.frontier() == Frontier.Ended }) {
                    WalkStop.END
                } else {
                    WalkStop.NOTHING_AVAILABLE
                }
                return
            }
            val newest = newestFrontier(active.map { it.frontier() })
            if (newest == Frontier.Uncovered) {
                for (source in active.filter { it.frontier() == Frontier.Uncovered }) {
                    fail(source, AsideReason.NOT_COVERED)
                }
                continue
            }
            if (newest == Frontier.Ended) {
                stop = WalkStop.END
                return
            }
            val at = (newest as Frontier.At).at
            if (visibleBetween(at, horizon) >= limits.want) {
                stop = WalkStop.ENOUGH
                return
            }
            val remaining = limits.requests - mainRequests
            if (remaining <= 0) {
                stop = WalkStop.REQUEST_LIMIT
                return
            }
            val target = target(at, active.map { it.id }.toSet())
            val behind = active
                .filter { (it.frontier() as? Frontier.At)?.at?.let { at -> at > target } == true }
                .sortedByDescending { (it.frontier() as Frontier.At).at }
            val chosen = distinctHosts(
                behind.ifEmpty {
                    active.filter { it.frontier() is Frontier.At }
                        .sortedByDescending { (it.frontier() as Frontier.At).at }
                },
                minOf(limits.parallel, remaining)
            )
            if (chosen.isEmpty()) {
                stop = WalkStop.NOTHING_AVAILABLE
                return
            }
            val pool = budgets(remaining, chosen.size)
            coroutineScope {
                chosen.mapIndexed { index, source ->
                    async { historyStep(source, pool[index], joining = false) }
                }.awaitAll()
            }
            rounds++
        }
        if (stop == null) {
            stop = when {
                mainRequests >= limits.requests -> WalkStop.REQUEST_LIMIT

                eligible.filter { it.id !in aside }.isEmpty() &&
                    eligible.all { it.frontier() == Frontier.Ended } -> WalkStop.END

                else -> WalkStop.ROUND_LIMIT
            }
        }
    }

    /** The oldest time that stored stories suggest holds [WalkLimits.want] more stories. */
    private suspend fun target(horizonAt: Instant, activeIds: Set<String>): Instant {
        val oldest = stories
            .stories(activeIds)
            .asSequence()
            .filter { !it.sortAt.isAfter(horizonAt) }
            .filter { visible(it) }
            .sortedByDescending { it.sortAt }
            .drop(limits.want - 1)
            .firstOrNull()
            ?.sortAt
        val fallback = if (horizonAt > Instant.MIN.plus(limits.targetWindow)) {
            horizonAt.minus(limits.targetWindow)
        } else {
            Instant.MIN
        }
        val target = oldest ?: fallback
        return if (target >= horizonAt && horizonAt > Instant.MIN.plus(limits.targetWindow)) {
            horizonAt.minus(limits.targetWindow)
        } else {
            target
        }
    }

    internal suspend fun visibleBetween(olderThan: Instant, atOrOlderThan: Instant): Int {
        if (atOrOlderThan == Instant.MIN || olderThan == Instant.MIN) return 0
        return stories.stories(displayIds).count { story ->
            story.sortAt > olderThan && story.sortAt <= atOrOlderThan && visible(story)
        }
    }

    private fun visible(story: StoredStory): Boolean =
        !request.hideRead ||
            story.firstReadAt == null ||
            !story.firstReadAt.isBefore(request.session.readBefore)

    private suspend fun historyStep(
        source: MutableSource,
        budget: Int,
        joining: Boolean
    ) = gate.step(source.id) {
        refreshLists(source)
        val list = source.newestList()
        if (list == null) {
            fail(source, AsideReason.NO_PROGRESS)
            return@step
        }
        val top = list.coverage.top
        if (top == null || top.ended) {
            fail(source, AsideReason.NOT_COVERED)
            return@step
        }
        val startedAt = clock.now()
        // The plan guesses the place from stored stories of this list. Stored rows are
        // only known per pipeline, and a pipeline's lists can hold different stories, so
        // counting them all would guess too far back and skip ties at the boundary.
        // A pipeline with a single list can safely use the count; several start at page 1.
        val ahead =
            if (source.lists.size == 1) {
                // Ties at the boundary may still be on the next pages, so count only
                // stories known to sit above it.
                stories.stories(setOf(source.id)).count { it.sortAt > top.oldestAt }
            } else {
                0
            }
        val before = frontierKey(list)
        val current = source.asSource()
        val step = recordHistory(list.coverage, list.rules, startedAt, ahead, budget) { cursor ->
            historyPage(current, list.id, cursor, joining)
        }
        apply(source, list.id, list.coverage, step.coverage, step.items)
        when (val status = step.status) {
            is StepStatus.SetAside -> {
                if (status.problem == StepProblem.UNFINISHED &&
                    budget < HISTORY_REQUEST_LIMIT
                ) {
                    // The walk ran out of requests, not the source of pages.
                    rejoinIfCaughtUp(source)
                } else {
                    fail(source, reasonFor(status))
                }
            }

            StepStatus.More -> {
                val after = step.coverage.top
                if (after != null && after.ended) {
                    rejoinIfCaughtUp(source)
                } else if (frontierKey(step.coverage) == before) {
                    fail(source, AsideReason.NO_PROGRESS)
                } else {
                    rejoinIfCaughtUp(source)
                }
            }

            is StepStatus.Ended -> rejoinIfCaughtUp(source)
        }
    }
}

/** Whether a frontier is a real time that is still above [horizon]. */
internal fun Frontier.isAhead(horizon: Instant): Boolean =
    this is Frontier.At && at.isAfter(horizon)

/** The horizon at which a session starts: the newest frontier among sources that take part. */
fun initialHorizon(sources: List<WalkSource>, screen: FeedScreen): Instant {
    val active = sources.filter { it.takesPart(screen) }
    if (active.isEmpty()) return Instant.MIN
    return frontierAt(newestFrontier(active.map { it.frontier() }))
}
