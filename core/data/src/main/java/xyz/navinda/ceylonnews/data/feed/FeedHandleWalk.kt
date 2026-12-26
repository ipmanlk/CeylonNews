package xyz.navinda.ceylonnews.data.feed

import java.time.Instant
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.update
import xyz.navinda.ceylonnews.ingest.timeline.FooterState
import xyz.navinda.ceylonnews.ingest.timeline.NetworkState
import xyz.navinda.ceylonnews.ingest.timeline.WalkRequest
import xyz.navinda.ceylonnews.ingest.timeline.WalkStop

private const val PREFETCH_REMAINING = 15

internal suspend fun FeedHandle.loadOlderLocked(force: Boolean) {
    if (mutableState.value.savedMode) return
    val network = mutableState.value.network
    if (network != NetworkState.READY) {
        enterSavedLocked(network)
        return
    }
    if (blockedByFooter(mutableState.value.footer) && !force) return
    if (walking) return
    val held = session.view.held
    if (held.size >= sessions.limits.maxHeld) {
        mutableState.update { it.copy(heldLimitReached = true) }
        return
    }
    walking = true
    val job = coroutineContext[Job]
    walkingJob = job
    try {
        setFooter(FooterState.Loading)
        while (true) {
            val outcome = try {
                sessions.hub.load(
                    WalkRequest(
                        session = session.view,
                        sources = session.sources,
                        screen = resolved.identity.screen,
                        hideRead = resolved.identity.hideRead,
                        network = mutableState.value.network,
                        key = walkKey()
                    )
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                val failed = FooterState.Failed(session.sources.map { it.name })
                applySessionChange(session, footer = failed)
                return
            }
            var next = session.afterWalk(outcome, sessions.stories)
            val nextFooter = outcome.footer
            if (mutableState.value.atTop && next.view.held.isNotEmpty()) {
                next = next.release(sessions.stories)
            }
            applySessionChange(next, footer = nextFooter)
            if (outcome.stop == WalkStop.HELD_LIMIT) {
                mutableState.update { it.copy(heldLimitReached = true) }
            }
            if (nextFooter is FooterState.Failed && autoRetryAvailable) {
                autoRetryAvailable = false
                setFooter(FooterState.Loading)
                continue
            }
            if (nextFooter !is FooterState.Failed) autoRetryAvailable = true
            break
        }
    } finally {
        walking = false
        if (walkingJob === job) walkingJob = null
    }
}

internal suspend fun FeedHandle.releaseHeldLocked() {
    val held = session.release(sessions.stories)
    autoRetryAvailable = true
    applySessionChange(
        held,
        footer = mutableState.value.footer,
        resetLoaded = true,
        refreshMinimum = 0,
        forcePaging = true
    )
}

internal suspend fun FeedHandle.recordScrollLocked(scroll: FeedScroll): Boolean {
    val st = mutableState.value
    var anchor = st.anchor
    val firstRow = scroll.firstVisibleId?.let { sessions.articleDao.byId(it) }
    val firstSort = scroll.firstVisibleSortAt
        ?: firstRow?.let { Instant.ofEpochMilli(it.sortAt) }
    if (scroll.firstVisibleId != null && firstSort != null) {
        anchor = FeedAnchor(
            articleId = scroll.firstVisibleId,
            sortAt = firstSort,
            rowId = scroll.firstVisibleRowId ?: firstRow?.rowId
        )
        sessions.recordAnchor(slot, anchor)
    }
    val lastRow = scroll.lastVisibleId?.let { sessions.articleDao.byId(it) }
    val lastSort = scroll.lastVisibleSortAt
        ?: lastRow?.let { Instant.ofEpochMilli(it.sortAt) }
    var deepest = st.deepestSeenAt
    if (lastSort != null && (deepest == null || lastSort.isBefore(deepest))) {
        deepest = lastSort
    }
    mutableState.update {
        it.copy(
            atTop = scroll.atTop,
            anchor = anchor,
            deepestSeenAt = deepest
        )
    }
    if (lastSort != null) {
        val seenAt = sessions.clock.nowMillis()
        val sortAt = lastSort.toSqlBound()
        for (pipelineId in session.displayIds) {
            sessions.pipelineDao.recordDeepest(pipelineId, sortAt, seenAt)
        }
    }
    if (scroll.atTop && session.view.held.isNotEmpty() && !st.savedMode) {
        releaseHeldLocked()
    }
    return shouldAskOlder(scroll)
}

internal fun FeedHandle.shouldAskOlder(scroll: FeedScroll): Boolean {
    val st = mutableState.value
    if (walking || st.savedMode || st.heldLimitReached) return false
    if (blockedByFooter(st.footer) && st.footer !is FooterState.Blocked) return false
    val loaded = maxOf(st.loadedCount, scroll.totalCount)
    val lastIndex = maxOf(
        scroll.lastVisibleIndex,
        scroll.visibleArticleIds.lastIndex
    )
    if (loaded == 0 && scroll.totalCount == 0) return true
    val remainingLoaded = loaded - lastIndex - 1
    if (remainingLoaded <= PREFETCH_REMAINING) return true
    if (st.totalVisible > 0 && st.totalVisible - lastIndex - 1 <= PREFETCH_REMAINING) {
        return true
    }
    return false
}
