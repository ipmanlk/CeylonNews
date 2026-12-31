package xyz.navinda.ceylonnews.data.feed

import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.update
import xyz.navinda.ceylonnews.ingest.timeline.FooterState
import xyz.navinda.ceylonnews.ingest.timeline.NetworkState

/**
 * Starts a new session. Returns true when it interrupted a walk that should run again: a feed
 * this short may have nothing to scroll, so the screen would never ask for older stories.
 */
internal suspend fun FeedHandle.pullRefreshLocked(): Boolean {
    val st = mutableState.value
    val detached = detachWalkLocked()
    val topRefresh = st.savedMode || st.footer == FooterState.BackOnline
    val anchor = if (topRefresh || st.atTop) null else st.anchor
    val request = currentRequest.copy(
        restoreArticleId = anchor?.articleId,
        restoreAnchor = anchor
    )
    val built = sessions.restart(this, request, anchor)
    applyBuilt(built, request, st.network)
    return detached != null && mutableState.value.totalVisible <= PREFETCH_REMAINING
}

internal suspend fun FeedHandle.restartAtTopLocked() {
    val st = mutableState.value
    detachWalkLocked()
    val request = currentRequest.copy(restoreArticleId = null, restoreAnchor = null)
    val built = sessions.restart(this, request, anchorOverride = null)
    applyBuilt(built, request, st.network)
}

/** Returns true when a walk should run now because the connection came back. */
internal suspend fun FeedHandle.resumeBlockedLocked(): Boolean {
    val network = mutableState.value.network
    if (network == NetworkState.READY) {
        return networkChangedLocked(NetworkState.READY)
    }
    setFooter(FooterState.Blocked(network))
    return false
}

internal suspend fun FeedHandle.startNewSessionLocked(anchor: FeedAnchor?, clearRestore: Boolean) {
    val st = mutableState.value
    detachWalkLocked()
    val request = if (clearRestore) {
        currentRequest
    } else {
        currentRequest.copy(
            restoreArticleId = anchor?.articleId,
            restoreAnchor = anchor
        )
    }
    val built = sessions.restart(this, request, anchor)
    applyBuilt(built, request, st.network)
}

internal suspend fun FeedHandle.enterSavedLocked(network: NetworkState) {
    detachWalkLocked()
    val saved = session.showSaved(sessions.stories)
    val query = sessions.sessionQuery(resolved, saved)
    val online = saved.view.onlineHorizon ?: session.view.horizon
    val divider = savedDividerPosition(sessions.feedDao, query, online)
    val footer = if (network == NetworkState.READY) {
        FooterState.None
    } else {
        FooterState.Blocked(network)
    }
    applySessionChange(
        saved,
        footer = footer,
        savedMode = true,
        divider = divider,
        network = network
    )
}

/** Applies a network change. Returns true when a walk the drop interrupted should run now. */
internal suspend fun FeedHandle.networkChangedLocked(network: NetworkState): Boolean {
    val st = mutableState.value
    if (st.network == network && st.blocked == (network != NetworkState.READY)) return false
    if (network != NetworkState.READY) {
        val detached = detachWalkLocked()
        if (detached != null || st.footer is FooterState.Failed) resumeAfterBlock = true
        if (st.footer !is FooterState.Blocked) {
            footerBeforeBlock = if (st.footer == FooterState.Loading && detached != null) {
                detached.footerBefore
            } else {
                st.footer
            }
        }
        val blocked = FooterState.Blocked(network)
        mutableState.update {
            it.copy(
                network = network,
                blocked = true,
                footer = blocked,
                footerAction = footerActionFor(blocked),
                canShowSaved = true
            )
        }
        return false
    }
    if (st.savedMode) {
        resumeAfterBlock = false
        val outcome = session.reconnect(st.deepestSeenAt)
        session = outcome.session
        if (outcome.footer == FooterState.BackOnline) {
            mutableState.update {
                it.copy(
                    network = NetworkState.READY,
                    blocked = false,
                    footer = FooterState.BackOnline,
                    footerAction = footerActionFor(FooterState.BackOnline),
                    canShowSaved = true
                )
            }
        } else {
            applySessionChange(
                session,
                footer = FooterState.None,
                savedMode = false,
                divider = null,
                network = NetworkState.READY
            )
        }
        return false
    }
    val prior = footerBeforeBlock
    footerBeforeBlock = null
    val footer = when {
        prior == null -> FooterState.None
        st.footer is FooterState.Blocked -> prior
        else -> st.footer
    }
    val resume = resumeAfterBlock
    resumeAfterBlock = false
    if (resume) autoRetryAvailable = true
    mutableState.update {
        it.copy(
            network = NetworkState.READY,
            blocked = false,
            footer = footer,
            footerAction = footerActionFor(footer),
            canShowSaved = false
        )
    }
    return resume
}

internal suspend fun FeedHandle.work(block: suspend () -> Unit) {
    if (isClosed) return
    try {
        worker.async { block() }.await()
    } catch (cancelled: CancellationException) {
        coroutineContext.ensureActive()
        return
    }
    coroutineContext.ensureActive()
}

internal suspend fun FeedHandle.syncArrivalsLocked() {
    if (mutableState.value.savedMode) return
    if (mutableState.value.totalVisible == 0) {
        // An empty feed has nothing to keep in place, and its horizon was set
        // before any story existed, so it starts again from what is stored.
        pullRefreshLocked()
        return
    }
    var next = session.holdArrivals(sessions.stories)
    if (mutableState.value.atTop && next.view.held.isNotEmpty()) {
        next = next.release(sessions.stories)
    }
    autoRetryAvailable = true
    applySessionChange(
        next,
        footer = mutableState.value.footer,
        resetLoaded = false,
        forcePaging = false
    )
}

/** Finds a story's row in the feed the session shows, or null when it is not shown. */
internal suspend fun FeedHandle.rowPositionOf(articleId: String): Int? {
    if (isClosed) return null
    val query = currentQuery ?: return null
    val total = sessions.feedDao.countVisible(
        language = query.language,
        pipelines = query.sqlPipelines,
        allPipelines = query.all,
        snapshotRow = query.snapshotRow,
        held = query.heldText,
        horizon = query.horizonMs,
        hideRead = if (query.hideRead) 1 else 0,
        readBefore = query.readBeforeMs
    )
    if (total <= 0) return null
    val position = sessions.feedDao.positionOf(
        articleId = articleId,
        language = query.language,
        pipelines = query.sqlPipelines,
        allPipelines = query.all,
        snapshotRow = query.snapshotRow,
        held = query.heldText,
        horizon = query.horizonMs,
        hideRead = if (query.hideRead) 1 else 0,
        readBefore = query.readBeforeMs
    )
    if (position !in 0 until total) return null
    val row = sessions.feedDao.storyAtOffset(
        language = query.language,
        pipelines = query.sqlPipelines,
        allPipelines = query.all,
        snapshotRow = query.snapshotRow,
        held = query.heldText,
        horizon = query.horizonMs,
        hideRead = if (query.hideRead) 1 else 0,
        readBefore = query.readBeforeMs,
        offset = position
    )
    return position.takeIf { row?.articleId == articleId }
}
