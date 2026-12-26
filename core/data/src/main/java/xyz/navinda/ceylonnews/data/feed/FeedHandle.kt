package xyz.navinda.ceylonnews.data.feed

import androidx.paging.Pager
import androidx.paging.PagingData
import androidx.paging.PagingSource
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import xyz.navinda.ceylonnews.data.store.StoredArticleEntity
import xyz.navinda.ceylonnews.ingest.timeline.FeedScreen
import xyz.navinda.ceylonnews.ingest.timeline.FooterState
import xyz.navinda.ceylonnews.ingest.timeline.NetworkState
import xyz.navinda.ceylonnews.ingest.timeline.WalkRequest
import xyz.navinda.ceylonnews.ingest.timeline.WalkStop

/** One screen's feed: plain state, a pager, and the actions a screen can call. */
class FeedHandle internal constructor(
    internal val sessions: FeedSessions,
    val slot: String,
    initial: BuiltSession,
    initialNetwork: NetworkState
) {
    private val job = SupervisorJob()
    internal val worker = CoroutineScope(sessions.scope.coroutineContext + job)
    internal val action = Mutex()

    internal var resolved: ResolvedFeed = initial.resolved
    internal var session: xyz.navinda.ceylonnews.ingest.timeline.FeedSession = initial.session
    internal var currentRequest: FeedRequest = initial.request
    internal var footerBeforeBlock: FooterState? = null
    internal var autoRetryAvailable = true
    internal var pausedAtMillis: Long? = null

    @Volatile
    internal var currentQuery: FeedQuery? = initial.query

    @Volatile
    internal var activeWalk: WalkToken? = null
    internal var walkingJob: Job? = null
    internal var pendingDeepest: PendingDeepest? = null
    internal var lastDeepestWriteAt: Long = Long.MIN_VALUE
    internal var deepestWriteCount: Long = 0
    internal var storyLookupCount: Long = 0
    internal val walking: Boolean get() = activeWalk != null

    @Volatile
    internal var isClosed: Boolean = false
        private set

    private val initialFooter: FooterState = if (initialNetwork == NetworkState.READY) {
        FooterState.None
    } else {
        FooterState.Blocked(initialNetwork)
    }

    internal val mutableState: MutableStateFlow<FeedState> = MutableStateFlow(
        initialFeedState(
            slot = slot,
            screen = initial.resolved.identity.screen,
            language = initial.resolved.identity.language,
            session = initial.session.view,
            request = initial.request,
            displayIds = initial.resolved.displayIds,
            hideRead = initial.resolved.identity.hideRead,
            footer = initialFooter,
            network = initialNetwork,
            restorePosition = initial.restorePosition,
            restoreStoryId = initial.restoreStoryId,
            deepestSeenAt = initial.anchor?.sortAt,
            anchor = initial.anchor,
            totalVisible = initial.totalVisible
        )
    )
    val state: StateFlow<FeedState> = mutableState.asStateFlow()

    internal fun querySnapshot(): FeedQuery? = currentQuery?.takeIf { !isClosed }

    private val coordinator = FeedPagingCoordinator { loaded ->
        if (!isClosed) mutableState.update { it.copy(loadedCount = loaded) }
    }

    private val pager = Pager(
        config = feedPagingConfig(),
        pagingSourceFactory = {
            FeedPagingSource(sessions.feedDao, coordinator)
        }
    )

    /** The one pager for this screen. Session changes invalidate it. */
    val paging: Flow<PagingData<StoredArticleEntity>> = pager.flow

    init {
        coordinator.setQuery(
            newQuery = initial.query,
            resetLoaded = true,
            refreshMinimum = initial.restorePosition + 1,
            force = true
        )
    }

    /** Asks for older stories; ignored while already walking or blocked by the footer. */
    suspend fun loadOlder() {
        if (isClosed) return
        work { runWalk(force = false) }
    }

    /** Retries the action the footer offers. */
    suspend fun retry() {
        if (isClosed) return
        work {
            val walk = action.withLock {
                val footer = mutableState.value.footer
                when (footer) {
                    FooterState.BackOnline -> {
                        restartAtTopLocked()
                        false
                    }

                    is FooterState.Blocked -> {
                        resumeBlockedLocked()
                        false
                    }

                    is FooterState.NothingUnread -> false

                    else -> {
                        autoRetryAvailable = true
                        true
                    }
                }
            }
            if (walk) runWalk(force = true)
        }
    }

    /** Keeps looking past a stretch with no unread stories. */
    suspend fun keepLooking() {
        if (isClosed) return
        work {
            val walk = action.withLock {
                if (mutableState.value.savedMode) return@withLock false
                autoRetryAvailable = true
                true
            }
            if (walk) runWalk(force = true)
        }
    }

    /** Releases held stories at the top of the list. */
    suspend fun releaseHeld() {
        if (isClosed) return
        work {
            action.withLock { releaseHeldLocked() }
        }
    }

    /** Captures stories written by a background refresh as held without moving the list. */
    suspend fun syncArrivals() {
        if (isClosed) return
        work {
            action.withLock {
                if (mutableState.value.savedMode) return@withLock
                if (mutableState.value.totalVisible == 0) {
                    // An empty feed has nothing to keep in place, and its horizon was set
                    // before any story existed, so it starts again from what is stored.
                    pullRefreshLocked()
                    return@withLock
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
        }
    }

    /** Starts a new session, releasing held stories and restoring the scroll position. */
    suspend fun pullRefresh() {
        if (isClosed) return
        work {
            action.withLock { pullRefreshLocked() }
        }
    }

    /** Alias for pull-to-refresh. */
    suspend fun refresh() = pullRefresh()

    /** Switches to the saved-stories view, showing every stored story. */
    suspend fun showSaved() {
        if (isClosed) return
        work {
            action.withLock {
                if (mutableState.value.savedMode) return@withLock
                enterSavedLocked(mutableState.value.network)
            }
        }
    }

    /** Records the scroll position, deepest story and whether older stories are needed. */
    suspend fun onScroll(scroll: FeedScroll) {
        if (isClosed) return
        work {
            var ask = false
            action.withLock {
                ask = recordScrollLocked(scroll)
            }
            if (ask) worker.launch { runWalk(force = false) }
        }
    }

    /** Records a network change. Only blocked state changes until the reader reaches the end. */
    suspend fun onNetworkChanged(network: NetworkState) {
        if (isClosed) return
        work {
            action.withLock { networkChangedLocked(network) }
        }
    }

    /** The row position of a story in this session's feed, or null when it is not shown. */
    suspend fun positionOf(articleId: String): Int? {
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

    /** Records leaving the screen; returning after thirty minutes starts a new session. */
    suspend fun onPause() {
        if (isClosed) return
        work {
            action.withLock {
                pausedAtMillis = sessions.clock.nowMillis()
                flushDeepestLocked()
            }
        }
    }

    /** Returns to the screen, starting a new session after thirty minutes away. */
    suspend fun onResume() {
        if (isClosed) return
        work {
            action.withLock {
                val paused = pausedAtMillis
                pausedAtMillis = null
                if (paused == null) return@withLock
                val away = sessions.clock.nowMillis() - paused
                if (away < THIRTY_MINUTES_MILLIS) return@withLock
                val alert = mutableState.value
                val anchor = if (alert.atTop) null else alert.anchor
                startNewSessionLocked(anchor, clearRestore = false)
            }
        }
    }

    /** Replaces the request; an identical feed stays open without restarting. */
    suspend fun reconfigure(request: FeedRequest) {
        if (isClosed) return
        work {
            val next = sessions.resolveRequest(request)
            if (next.identity == resolved.identity) {
                currentRequest = request
                mutableState.update { it.copy(request = request) }
                return@work
            }
            action.withLock {
                if (isClosed) return@withLock
                detachWalkLocked()
                val built = sessions.restart(
                    this,
                    request,
                    anchorOverride = mutableState.value.anchor
                )
                applyBuilt(built, request, mutableState.value.network)
            }
        }
    }

    /** Cancels any in-flight work and removes this screen from the open slots. */
    suspend fun close() {
        if (isClosed) return
        withContext(NonCancellable) {
            isClosed = true
            mutableState.update { it.copy(closed = true) }
            action.withLock {
                flushDeepestLocked()
                detachWalkLocked()
            }
            job.cancelAndJoin()
            sessions.removeHandle(slot, this@FeedHandle)
        }
    }

    internal suspend fun applySessionChange(
        next: xyz.navinda.ceylonnews.ingest.timeline.FeedSession,
        footer: FooterState = mutableState.value.footer,
        resetLoaded: Boolean = false,
        refreshMinimum: Int = 0,
        forcePaging: Boolean = false,
        savedMode: Boolean = mutableState.value.savedMode,
        divider: Int? = mutableState.value.dividerPosition,
        network: NetworkState = mutableState.value.network
    ) {
        session = next
        val query = sessions.sessionQuery(resolved, session)
        currentQuery = query
        val total = sessions.feedDao.countVisible(query)
        val held = session.view.held
        val latest = if (held.isEmpty()) {
            0
        } else {
            sessions.stories.latestRows(session.displayIds, held).size
        }
        val limitReached = held.size >= sessions.limits.maxHeld
        coordinator.setQuery(
            newQuery = query,
            resetLoaded = resetLoaded,
            refreshMinimum = refreshMinimum,
            force = forcePaging
        )
        mutableState.update {
            it.copy(
                session = session.view,
                displayIds = resolved.displayIds,
                hideRead = resolved.identity.hideRead,
                footer = footer,
                footerAction = footerActionFor(footer),
                newStoriesCount = latest,
                heldCount = held.size,
                heldLimitReached = limitReached,
                savedMode = savedMode,
                dividerPosition = divider,
                totalVisible = total,
                loadedCount = coordinator.currentLoadedCount(),
                network = network,
                blocked = network != NetworkState.READY,
                canShowSaved = network != NetworkState.READY || savedMode
            )
        }
    }

    internal fun applyBuilt(built: BuiltSession, request: FeedRequest, network: NetworkState) {
        resolved = built.resolved
        session = built.session
        currentQuery = built.query
        currentRequest = request
        footerBeforeBlock = null
        autoRetryAvailable = true
        pausedAtMillis = null
        val footer = if (network == NetworkState.READY) {
            FooterState.None
        } else {
            FooterState.Blocked(network)
        }
        mutableState.value = initialFeedState(
            slot = slot,
            screen = built.resolved.identity.screen,
            language = built.resolved.identity.language,
            session = built.session.view,
            request = request,
            displayIds = built.resolved.displayIds,
            hideRead = built.resolved.identity.hideRead,
            footer = footer,
            network = network,
            restorePosition = built.restorePosition,
            restoreStoryId = built.restoreStoryId,
            deepestSeenAt = built.anchor?.sortAt,
            anchor = built.anchor,
            totalVisible = built.totalVisible
        )
        coordinator.setQuery(
            newQuery = built.query,
            resetLoaded = true,
            refreshMinimum = built.restorePosition + 1,
            force = true
        )
    }

    internal fun setFooter(footer: FooterState) {
        mutableState.update {
            it.copy(footer = footer, footerAction = footerActionFor(footer))
        }
    }

    internal fun blockedByFooter(footer: FooterState): Boolean = when (footer) {
        FooterState.None, FooterState.Loading -> false
        else -> true
    }

    private companion object {
        const val THIRTY_MINUTES_MILLIS = 30 * 60_000L
    }
}
