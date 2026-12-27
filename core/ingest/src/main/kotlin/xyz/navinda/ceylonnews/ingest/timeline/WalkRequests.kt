package xyz.navinda.ceylonnews.ingest.timeline

import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import xyz.navinda.ceylonnews.ingest.engine.FailureKind
import xyz.navinda.ceylonnews.ingest.engine.Item
import xyz.navinda.ceylonnews.ingest.engine.ListResult

/** The detail a refresh service sends when a publisher asked for a full day's pause. */
internal const val DAILY_LIMIT_DETAIL = "daily_limit"

/** Reads a list's coverage from the database before a step starts. */
internal suspend fun WalkRun.readCoverage(source: MutableSource, listId: String) {
    val current = saver.coverage(source.id, listId) ?: return
    setCoverage(source, listId, current)
}

internal suspend fun WalkRun.setCoverage(
    source: MutableSource,
    listId: String,
    coverage: ListCoverage
) {
    state.withLock {
        val index = source.lists.indexOfFirst { it.id == listId }
        if (index >= 0) source.lists[index] = source.lists[index].copy(coverage = coverage)
    }
}

/**
 * Saves a step's items and coverage. The items are stored even when another writer
 * changed the list first, in which case its coverage is taken over.
 */
internal suspend fun WalkRun.apply(
    source: MutableSource,
    listId: String,
    from: ListCoverage,
    coverage: ListCoverage,
    items: List<Item>
) {
    withContext(NonCancellable) {
        val answer = saver.save(source.id, listId, from, coverage, items)
        when (answer) {
            SaveAnswer.Saved -> setCoverage(source, listId, coverage)
            is SaveAnswer.Changed -> setCoverage(source, listId, answer.coverage)
        }
    }
}

/** Rejoins a set-aside source once its frontier reaches the session horizon. */
internal suspend fun WalkRun.rejoinIfCaughtUp(source: MutableSource) {
    state.withLock {
        if (source.id in outOfDate && source.lists.any {
                (source.id to it.id) !in refreshed
            }
        ) {
            return
        }
        if (atOrBelow(source.frontier(), horizon)) aside.remove(source.id)
    }
}

internal suspend fun WalkRun.fail(source: MutableSource, reason: AsideReason) {
    state.withLock {
        attempted += source.id
        aside[source.id] = reason
        stopIfNothingLeft()
    }
}

/** Called with [state] held. */
internal fun WalkRun.stopIfNothingLeft() {
    if (eligible.isEmpty()) return
    if (!eligible.all { it.id in aside }) return
    // A source that has not been tried yet can still join or catch up.
    if (eligible.any { it.id !in attempted }) return
    stop = WalkStop.NOTHING_AVAILABLE
}

/** Picks up to [limit] sources that keep parallel requests on different hosts. */
internal fun WalkRun.distinctHosts(
    candidates: List<MutableSource>,
    limit: Int
): List<MutableSource> {
    val hosts = mutableSetOf<String>()
    val selected = mutableListOf<MutableSource>()
    for (candidate in candidates) {
        if (selected.size >= limit) break
        if (hosts.add(candidate.source.host)) selected += candidate
    }
    return selected
}

/** Splits the remaining requests across this round's sources, oldest first. */
internal fun budgets(remaining: Int, count: Int): IntArray {
    val budgets = IntArray(count)
    for (index in 0 until remaining) budgets[index % count]++
    return budgets
}

internal suspend fun WalkRun.newestPage(
    source: WalkSource,
    listId: String,
    fresh: Boolean
): ListResult = counted(joining = true) {
    pages.newest(source, listId, fresh)
}

internal suspend fun WalkRun.historyPage(
    source: WalkSource,
    listId: String,
    cursor: Cursor?,
    joining: Boolean
): ListResult = counted(joining) {
    pages.history(source, listId, cursor)
}

/** Reads a list's older pages, saving the ones already read when the walk is cancelled. */
internal suspend fun WalkRun.readHistory(
    source: MutableSource,
    list: WalkList,
    startedAt: Instant,
    storedAhead: Int,
    budget: Int,
    joining: Boolean
): HistoryStep {
    val current = source.asSource()
    var read: HistoryStep? = null
    return try {
        recordHistory(
            list.coverage,
            list.rules,
            startedAt,
            storedAhead,
            budget,
            onProgress = { read = it }
        ) { cursor -> historyPage(current, list.id, cursor, joining) }
    } catch (cancelled: CancellationException) {
        read?.let { apply(source, list.id, list.coverage, it.coverage, it.items) }
        throw cancelled
    }
}

/** Counts one request against its budget and stops it at the per-request timeout. */
internal suspend fun WalkRun.counted(
    joining: Boolean,
    call: suspend () -> ListResult
): ListResult {
    val allowed = state.withLock {
        if (joining) {
            if (joinRequests >= limits.joinRequests) {
                false
            } else {
                joinRequests++
                true
            }
        } else {
            if (mainRequests >= limits.requests) {
                false
            } else {
                mainRequests++
                true
            }
        }
    }
    if (!allowed) return ListResult.Failed(FailureKind.HTTP, detail = "request limit")
    val answer = try {
        withTimeoutOrNull(limits.perRequest.toMillis()) { call() }
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        ListResult.Failed(FailureKind.NETWORK, detail = error.message)
    }
    return answer ?: ListResult.Failed(FailureKind.TIMEOUT, detail = "no answer")
}

internal fun reasonFor(result: ListResult.Failed): AsideReason =
    if (result.kind == FailureKind.RATE_LIMITED && result.detail == DAILY_LIMIT_DETAIL) {
        AsideReason.DAILY_LIMIT
    } else {
        AsideReason.FAILED
    }

internal fun reasonFor(status: StepStatus.SetAside): AsideReason =
    when (status.problem) {
        StepProblem.NOT_COVERED -> AsideReason.NOT_COVERED

        StepProblem.UNFINISHED, StepProblem.DOUBTFUL, StepProblem.EMPTY_PAGE,
        StepProblem.BOT_CHECK, StepProblem.WRONG_TYPE -> AsideReason.FAILED

        StepProblem.FAILED ->
            if (status.failure == FailureKind.RATE_LIMITED &&
                status.detail == DAILY_LIMIT_DETAIL
            ) {
                AsideReason.DAILY_LIMIT
            } else {
                AsideReason.FAILED
            }
    }

/** The frontier as a comparable key, so a step can tell whether it moved. */
internal fun frontierKey(coverage: ListCoverage): Any? =
    when (val frontier = coverage.frontierAt(null)) {
        Frontier.Uncovered -> "uncovered"
        Frontier.Ended -> "ended"
        is Frontier.At -> frontier.at
    }

internal fun frontierKey(list: WalkList): Any? = frontierKey(list.coverage)
