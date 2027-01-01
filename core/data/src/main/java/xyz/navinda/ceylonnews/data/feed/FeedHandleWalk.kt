package xyz.navinda.ceylonnews.data.feed

import java.time.Instant
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import xyz.navinda.ceylonnews.data.store.StoreWork
import xyz.navinda.ceylonnews.data.store.StoredArticleEntity
import xyz.navinda.ceylonnews.ingest.timeline.FooterState
import xyz.navinda.ceylonnews.ingest.timeline.ListCoverage
import xyz.navinda.ceylonnews.ingest.timeline.NetworkState
import xyz.navinda.ceylonnews.ingest.timeline.WalkOutcome
import xyz.navinda.ceylonnews.ingest.timeline.WalkRequest
import xyz.navinda.ceylonnews.ingest.timeline.WalkSource
import xyz.navinda.ceylonnews.ingest.timeline.WalkStop

internal const val PREFETCH_REMAINING = 15
private const val DEEPEST_WRITE_INTERVAL_MILLIS = 2_000L

/** Walks in a row that may read on without reaching an older time before a retry is offered. */
private const val MAX_STALLED_WALKS = 3

/** Identifies one running walk so a replaced session can discard its result. */
internal class WalkToken(val footerBefore: FooterState, val epoch: Long) {
    var stalledWalks = 0
}

/** The deepest position waiting for the next database write. */
internal data class PendingDeepest(
    val pipelineIds: List<String>,
    val sortAt: Long,
    val seenAt: Long
)

internal suspend fun FeedHandle.runWalk(force: Boolean) {
    val epoch = StoreWork.epoch
    val job = coroutineContext[Job]
    val token = action.withLock { startWalkLocked(force, job, epoch) } ?: return
    try {
        while (true) {
            val request = action.withLock {
                if (activeWalk !== token || isClosed || StoreWork.epoch != token.epoch) return
                walkRequestLocked()
            }
            // The walk writes stories and coverage, so it shares the store with refresh and
            // waits out a reset or cleanup. It runs outside the handle's lock. A reset that
            // starts while the walk waits or runs retires it before another step begins.
            val outcome = try {
                StoreWork.shared {
                    if (StoreWork.epoch != token.epoch) {
                        null
                    } else {
                        sessions.hub.load(request)
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                action.withLock {
                    if (activeWalk !== token || isClosed) return
                    val failed = FooterState.Failed(session.sources.map { it.name })
                    applySessionChange(session, footer = failed)
                    finishWalkLocked(token)
                }
                return
            }
            if (outcome == null) return
            val again = StoreWork.shared {
                action.withLock {
                    if (activeWalk !== token || isClosed || StoreWork.epoch != token.epoch) {
                        false
                    } else {
                        applyWalkOutcomeLocked(outcome, token)
                    }
                }
            }
            if (!again) return
        }
    } finally {
        withContext(NonCancellable) {
            action.withLock {
                if (activeWalk === token) {
                    // Cancelled before an outcome was applied: the footer this walk set while
                    // loading goes back to what it was, so no spinner outlives the walk.
                    if (mutableState.value.footer == FooterState.Loading) {
                        setFooter(token.footerBefore)
                    }
                    finishWalkLocked(token)
                }
            }
        }
    }
}

internal suspend fun FeedHandle.startWalkLocked(
    force: Boolean,
    job: Job?,
    epoch: Long
): WalkToken? {
    if (mutableState.value.savedMode) return null
    val network = mutableState.value.network
    if (network != NetworkState.READY) {
        detachWalkLocked()
        enterSavedLocked(network)
        return null
    }
    if (blockedByFooter(mutableState.value.footer) && !force) return null
    if (activeWalk != null) return null
    val held = session.view.held
    if (held.size >= sessions.limits.maxHeld) {
        mutableState.update { it.copy(heldLimitReached = true) }
        return null
    }
    val token = WalkToken(mutableState.value.footer, epoch)
    activeWalk = token
    walkingJob = job
    setFooter(FooterState.Loading)
    return token
}

internal fun FeedHandle.walkRequestLocked(): WalkRequest = WalkRequest(
    session = session.view,
    sources = session.sources,
    screen = resolved.identity.screen,
    hideRead = resolved.identity.hideRead,
    network = mutableState.value.network,
    key = walkKey()
)

internal suspend fun FeedHandle.applyWalkOutcomeLocked(
    outcome: WalkOutcome,
    token: WalkToken
): Boolean {
    lastWalkMoved = outcome.horizon < session.view.horizon
    val visibleBefore = mutableState.value.totalVisible
    val readFurther = coverageOf(outcome.sources) != coverageOf(session.sources)
    val next = session.afterWalk(outcome, sessions.stories)
    applySessionChange(next, footer = outcome.footer)
    if (outcome.footer == FooterState.Loading) {
        // The walk used up its limits with more left to load. New rows make the screen report
        // its position again, which starts the next walk. Without new rows nothing would, so
        // the walk goes on while it reaches older stories. A few more walks may read on without
        // an older time, because many stories can share one. After that a retry is offered.
        val added = mutableState.value.totalVisible > visibleBefore
        autoRetryAvailable = true
        if (lastWalkMoved) token.stalledWalks = 0
        val readsOn = readFurther && token.stalledWalks++ < MAX_STALLED_WALKS
        if (!added && (lastWalkMoved || readsOn)) return true
        setFooter(
            if (added) FooterState.None else FooterState.Failed(session.sources.map { it.name })
        )
        finishWalkLocked(token)
        return false
    }
    val nextFooter = outcome.footer
    if (outcome.stop == WalkStop.HELD_LIMIT) {
        mutableState.update { it.copy(heldLimitReached = true) }
    }
    if (nextFooter is FooterState.Failed && autoRetryAvailable) {
        autoRetryAvailable = false
        setFooter(FooterState.Loading)
        return true
    }
    if (nextFooter !is FooterState.Failed) autoRetryAvailable = true
    finishWalkLocked(token)
    return false
}

private fun coverageOf(sources: List<WalkSource>): Map<String, List<ListCoverage>> =
    sources.associate { source -> source.id to source.lists.map { it.coverage } }

internal fun FeedHandle.finishWalkLocked(token: WalkToken) {
    if (activeWalk !== token) return
    activeWalk = null
    walkingJob = null
}

internal fun FeedHandle.detachWalkLocked(): WalkToken? {
    val token = activeWalk ?: return null
    activeWalk = null
    val job = walkingJob
    walkingJob = null
    job?.cancel()
    return token
}

internal suspend fun FeedHandle.releaseHeldLocked() {
    if (mutableState.value.savedMode) {
        val released = session.release(sessions.stories)
        autoRetryAvailable = true
        applySessionChange(
            released,
            footer = mutableState.value.footer,
            resetLoaded = true,
            refreshMinimum = 0,
            forcePaging = true
        )
        return
    }
    // A fresh session at the top gives every source, including one that joined
    // late, its full place in the list.
    restartAtTopLocked()
}

internal suspend fun FeedHandle.recordScrollLocked(scroll: FeedScroll): Boolean {
    val st = mutableState.value
    var anchor = st.anchor
    val firstId = scroll.firstVisibleId
    var firstRow: StoredArticleEntity? = null
    val needFirstRow = firstId != null &&
        (scroll.firstVisibleSortAt == null || scroll.firstVisibleRowId == null)
    if (needFirstRow) {
        storyLookupCount++
        firstRow = sessions.articleDao.byId(firstId)
    }
    val firstSort = scroll.firstVisibleSortAt
        ?: firstRow?.let { Instant.ofEpochMilli(it.sortAt) }
    if (firstId != null && firstSort != null) {
        anchor = FeedAnchor(
            articleId = firstId,
            sortAt = firstSort,
            rowId = scroll.firstVisibleRowId ?: firstRow?.rowId
        )
        sessions.recordAnchor(slot, anchor)
    }
    var lastSort = scroll.lastVisibleSortAt
    if (lastSort == null) {
        val lastId = scroll.lastVisibleId
        if (lastId != null) {
            storyLookupCount++
            val lastRow = sessions.articleDao.byId(lastId)
            lastSort = lastRow?.let { Instant.ofEpochMilli(it.sortAt) }
        }
    }
    var deepest = st.deepestSeenAt
    var deeper: Instant? = null
    if (lastSort != null && (deepest == null || !lastSort.isAfter(deepest))) {
        if (deepest == null || lastSort.isBefore(deepest)) {
            deepest = lastSort
        }
        deeper = lastSort
    }
    mutableState.update {
        it.copy(
            atTop = scroll.atTop,
            anchor = anchor,
            deepestSeenAt = deepest
        )
    }
    if (deeper != null) {
        val seenAt = sessions.clock.nowMillis()
        val pending = PendingDeepest(
            pipelineIds = session.displayIds.toList(),
            sortAt = deeper.toSqlBound(),
            seenAt = seenAt
        )
        val lastWrite = lastDeepestWriteAt
        if (lastWrite == Long.MIN_VALUE ||
            seenAt - lastWrite >= DEEPEST_WRITE_INTERVAL_MILLIS
        ) {
            writeDeepestLocked(pending)
        } else {
            pendingDeepest = pending
        }
    }
    return shouldAskOlder(scroll)
}

internal suspend fun FeedHandle.writeDeepestLocked(record: PendingDeepest) {
    if (record.pipelineIds.isEmpty()) {
        pendingDeepest = null
        return
    }
    deepestWriteCount++
    sessions.pipelineDao.recordDeepestAll(record.pipelineIds, record.sortAt, record.seenAt)
    lastDeepestWriteAt = sessions.clock.nowMillis()
    pendingDeepest = null
}

internal suspend fun FeedHandle.flushDeepestLocked() {
    val pending = pendingDeepest ?: return
    writeDeepestLocked(pending)
}

internal fun FeedHandle.walkKey(): String {
    val pipelines = session.sources
        .filter { it.takesPart(session.screen) }
        .map { it.id }
        .sorted()
        .joinToString(",")
    return "feed;pipelines=$pipelines;hide=${resolved.identity.hideRead}"
}

internal fun FeedHandle.shouldAskOlder(scroll: FeedScroll): Boolean {
    val st = mutableState.value
    if (walking || st.savedMode || st.heldLimitReached) return false
    if (blockedByFooter(st.footer) && st.footer !is FooterState.Blocked) return false
    val remaining = st.totalVisible - scroll.lastVisibleIndex - 1
    return remaining <= PREFETCH_REMAINING
}
