package xyz.navinda.ceylonnews.data.feed

import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.update
import xyz.navinda.ceylonnews.ingest.timeline.FooterState
import xyz.navinda.ceylonnews.ingest.timeline.NetworkState

internal suspend fun FeedHandle.pullRefreshLocked() {
    val st = mutableState.value
    detachWalkLocked()
    val topRefresh = st.savedMode || st.footer == FooterState.BackOnline
    val anchor = if (topRefresh || st.atTop) null else st.anchor
    val request = currentRequest.copy(
        restoreArticleId = anchor?.articleId,
        restoreAnchor = anchor
    )
    val built = sessions.restart(this, request, anchor)
    applyBuilt(built, request, st.network)
}

internal suspend fun FeedHandle.restartAtTopLocked() {
    val st = mutableState.value
    detachWalkLocked()
    val request = currentRequest.copy(restoreArticleId = null, restoreAnchor = null)
    val built = sessions.restart(this, request, anchorOverride = null)
    applyBuilt(built, request, st.network)
}

internal suspend fun FeedHandle.resumeBlockedLocked() {
    val network = mutableState.value.network
    if (network == NetworkState.READY) {
        networkChangedLocked(NetworkState.READY)
    } else {
        setFooter(FooterState.Blocked(network))
    }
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
    val saved = session.showSaved(sessions.stories, network)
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

internal suspend fun FeedHandle.networkChangedLocked(network: NetworkState) {
    val st = mutableState.value
    if (st.network == network && st.blocked == (network != NetworkState.READY)) return
    if (network != NetworkState.READY) {
        val detached = detachWalkLocked()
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
        return
    }
    if (st.savedMode) {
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
        return
    }
    val prior = footerBeforeBlock
    footerBeforeBlock = null
    val footer = when {
        prior == null -> FooterState.None
        st.footer is FooterState.Blocked -> prior
        else -> st.footer
    }
    mutableState.update {
        it.copy(
            network = NetworkState.READY,
            blocked = false,
            footer = footer,
            footerAction = footerActionFor(footer),
            canShowSaved = false
        )
    }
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
