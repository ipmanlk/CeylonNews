package xyz.navinda.ceylonnews.ui.common.feed

import androidx.paging.PagingData
import androidx.paging.map
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import xyz.navinda.ceylonnews.data.feed.FeedFooterAction
import xyz.navinda.ceylonnews.data.feed.FeedRequest
import xyz.navinda.ceylonnews.data.feed.FeedScroll
import xyz.navinda.ceylonnews.data.feed.FeedState
import xyz.navinda.ceylonnews.data.feed.RefreshProgress
import xyz.navinda.ceylonnews.data.feed.RefreshRequest
import xyz.navinda.ceylonnews.data.feed.footerActionFor
import xyz.navinda.ceylonnews.data.feed.toFeedItem
import xyz.navinda.ceylonnews.data.model.FeedItem
import xyz.navinda.ceylonnews.ingest.timeline.FeedScreen
import xyz.navinda.ceylonnews.ingest.timeline.FooterState
import xyz.navinda.ceylonnews.ingest.timeline.NetworkState
import xyz.navinda.ceylonnews.ingest.timeline.SessionView

/** The first page's load state before the screen can decide what to draw. */
enum class FeedFirstLoad {
    WAITING,
    READY,
    EMPTY
}

/** The small state a feed screen renders around its paging list. */
data class FeedUiState(
    val slot: String = "",
    val screen: FeedScreen = FeedScreen.HOME,
    val language: String = "",
    val footer: FooterState = FooterState.None,
    val footerAction: FeedFooterAction = FeedFooterAction.NONE,
    val newStoriesCount: Int = 0,
    val heldCount: Int = 0,
    val heldLimitReached: Boolean = false,
    val savedMode: Boolean = false,
    val refreshing: Boolean = false,
    val refreshFailed: Boolean = false,
    val syncing: Boolean = false,
    val progress: RefreshProgress? = null,
    val progressFraction: Float = 0f,
    val dividerPosition: Int? = null,
    val restorePosition: Int = 0,
    val restoreStoryId: String? = null,
    val firstLoad: FeedFirstLoad = FeedFirstLoad.WAITING,
    val totalVisible: Int = 0,
    val loadedCount: Int = 0,
    val atTop: Boolean = true,
    val blocked: Boolean = false,
    val network: NetworkState = NetworkState.READY,
    val canShowSaved: Boolean = true,
    val displayIds: Set<String> = emptySet(),
    val hideRead: Boolean = false,
    val session: SessionView? = null,
    val closed: Boolean = false
)

private data class LocalFeedState(
    val refreshing: Boolean = false,
    val refreshFailed: Boolean = false,
    val syncing: Boolean = false,
    val progress: RefreshProgress? = null,
    val network: NetworkState = NetworkState.READY,
    val pagingSeen: Boolean = false,
    val closed: Boolean = false
)

/**
 * Screen-facing owner for one feed slot: opens the handle, coalesces reconfigures to the
 * latest request, publishes one feed state and carries refresh requests.
 */
class FeedController(
    private val gateway: FeedGateway,
    private val refresh: FeedRefreshGateway,
    private val reads: FeedReadLookup,
    private val network: FeedNetwork,
    scope: CoroutineScope,
    private val closeScope: CoroutineScope
) {
    private val workScope = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext[Job]))
    private val local = MutableStateFlow(LocalFeedState(network = network.state.value))
    private val handleState = MutableStateFlow<FeedState?>(null)
    private val activeHandle = MutableStateFlow<FeedScreenHandle?>(null)
    private val desired = MutableStateFlow<FeedRequest?>(null)
    private val signal = Channel<Unit>(Channel.CONFLATED)
    private val refreshMutex = Mutex()
    private val publishLock = Mutex()
    private val desiredVersion = AtomicLong(0)
    private val appliedVersion = AtomicLong(0)
    private val pendingArrivalSync = AtomicBoolean(false)
    private var liveHandle: FeedScreenHandle? = null
    private var appliedRequest: FeedRequest? = null
    private var stateJob: Job? = null
    private var closed = false

    val state: StateFlow<FeedUiState> =
        combine(handleState, local, network.state) { handle, localState, networkNow ->
            feedUiState(handle, localState, networkNow, desired.value)
        }
            .stateIn(
                workScope,
                SharingStarted.Eagerly,
                FeedUiState(network = network.state.value)
            )

    @OptIn(ExperimentalCoroutinesApi::class)
    val feed: Flow<PagingData<FeedItem>> =
        activeHandle.flatMapLatest { handle ->
            if (handle == null) {
                flowOf(PagingData.empty())
            } else {
                combine(handle.paging, reads.observeRows()) { paging, readRows ->
                    local.update { it.copy(pagingSeen = true) }
                    val read = readRows.toSet()
                    paging.map { row -> row.toFeedItem(row.rowId in read) }
                }
            }
        }

    init {
        workScope.launch {
            configureLoop()
        }
        workScope.launch {
            network.state.collect { current ->
                local.update { it.copy(network = current) }
                activeHandle.value?.onNetworkChanged(current)
            }
        }
        workScope.launch {
            refresh.progress.collect { current ->
                if (local.value.refreshing || local.value.syncing) {
                    local.update { it.copy(progress = current) }
                }
            }
        }
    }

    /** Replaces the desired feed request. Rapid calls apply only the newest one. */
    fun configure(request: FeedRequest) {
        if (closed) return
        desired.value = request
        desiredVersion.incrementAndGet()
        signal.trySend(Unit)
    }

    private suspend fun configureLoop() {
        while (workScope.isActive) {
            signal.receive()
            while (workScope.isActive) {
                val request = desired.value ?: break
                val version = desiredVersion.get()
                val current = liveHandle
                val opened: FeedScreenHandle
                if (current == null || current.state.value.slot != request.slot) {
                    if (current != null) {
                        closeScope.launch { runCatching { current.close() } }
                        liveHandle = null
                    }
                    opened = gateway.open(request)
                    if (closed) {
                        closeScope.launch { runCatching { opened.close() } }
                        return
                    }
                    liveHandle = opened
                } else {
                    opened = current
                    opened.reconfigure(request)
                }
                if (version != desiredVersion.get()) continue
                if (closed) {
                    closeScope.launch { runCatching { opened.close() } }
                    return
                }
                publishLock.withLock {
                    appliedVersion.set(version)
                    appliedRequest = request
                    activeHandle.value = opened
                    handleState.value = opened.state.value
                    stateJob?.cancel()
                    stateJob = workScope.launch {
                        opened.state.collect { next ->
                            if (appliedVersion.get() == desiredVersion.get() &&
                                activeHandle.value === opened &&
                                !closed
                            ) {
                                handleState.value = next
                            }
                        }
                    }
                    local.update { it.copy(pagingSeen = false) }
                }
                opened.onNetworkChanged(local.value.network)
                if (pendingArrivalSync.compareAndSet(true, false)) {
                    workScope.launch { runCatching { opened.syncArrivals() } }
                }
                break
            }
        }
    }

    fun loadOlder() = onHandle { it.loadOlder() }

    fun retryFooter() = onHandle { it.retry() }

    fun keepLooking() = onHandle { it.keepLooking() }

    fun releaseHeld() = onHandle { it.releaseHeld() }

    fun showSaved() = onHandle { it.showSaved() }

    fun syncArrivals() = onHandle { it.syncArrivals() }

    fun onScroll(scroll: FeedScroll) = onHandle { it.onScroll(scroll) }

    fun onPause() = onHandle { it.onPause() }

    fun onResume() = onHandle { it.onResume() }

    fun onNetworkChanged(networkNow: NetworkState) {
        local.update { it.copy(network = networkNow) }
        onHandle { it.onNetworkChanged(networkNow) }
    }

    suspend fun positionOf(articleId: String): Int? =
        runCatching { activeHandle.value?.positionOf(articleId) }.getOrNull()

    fun consumeRefreshFailure() {
        local.update { it.copy(refreshFailed = false) }
    }

    /** Refreshes due pipelines quietly after the first page and folds arrivals in. */
    fun refreshOnOpen() {
        launchArrivalRefresh(foreground = true)
    }

    /** Refreshes due pipelines for background arrivals without showing a failure. */
    fun refreshArrivals() {
        launchArrivalRefresh(foreground = false)
    }

    private fun launchArrivalRefresh(foreground: Boolean) {
        workScope.launch {
            refreshMutex.withLock {
                val request = desired.value ?: return@withLock
                val networkNow = network.current()
                local.update { it.copy(network = networkNow) }
                if (networkNow != NetworkState.READY) return@withLock
                local.update {
                    it.copy(syncing = true, progress = refresh.progress.value)
                }
                try {
                    refresh.refresh(
                        refreshRequest(request, foreground = foreground, force = false, networkNow)
                    )
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    return@withLock
                } finally {
                    local.update { it.copy(syncing = false, progress = null) }
                }
                val handle = activeHandle.value
                if (handle == null) {
                    pendingArrivalSync.set(true)
                } else {
                    handle.syncArrivals()
                }
            }
        }
    }

    /** Pull to refresh: runs the refresh service and only starts a new session on success. */
    fun pullRefresh() {
        workScope.launch {
            refreshMutex.withLock {
                val request = desired.value ?: appliedRequest ?: return@withLock
                val networkNow = network.current()
                local.update { it.copy(network = networkNow) }
                if (networkNow != NetworkState.READY) return@withLock
                local.update {
                    it.copy(
                        refreshing = true,
                        refreshFailed = false,
                        progress = refresh.progress.value
                    )
                }
                var failed = false
                try {
                    val report = refresh.refresh(
                        refreshRequest(request, foreground = true, force = true, networkNow)
                    )
                    failed = report.completeFailure
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    failed = true
                } finally {
                    local.update { it.copy(refreshing = false, progress = null) }
                }
                if (failed) {
                    local.update { it.copy(refreshFailed = true) }
                    return@withLock
                }
                activeHandle.value?.pullRefresh()
            }
        }
    }

    private fun refreshRequest(
        request: FeedRequest,
        foreground: Boolean,
        force: Boolean,
        networkNow: NetworkState
    ): RefreshRequest {
        val language = request.language
            ?: appliedRequest?.language
            ?: activeHandle.value?.state?.value?.language
        val sourceIds = when {
            request.screen == FeedScreen.SOURCE -> request.sourceId
                ?.takeIf { it.isNotBlank() }
                ?.let { setOf(it) }

            request.selectedSources != null -> request.selectedSources
                ?.filter { it.isNotBlank() }
                ?.toSet()
                ?.takeIf { it.isNotEmpty() }

            else -> null
        }
        return RefreshRequest(
            language = language,
            sourceIds = sourceIds,
            foreground = foreground,
            force = force,
            network = networkNow
        )
    }

    /** Closes the open handle in the outliving scope and stops this controller's work. */
    fun close() {
        if (closed) return
        closed = true
        local.update { it.copy(closed = true) }
        val handle = liveHandle ?: activeHandle.value
        liveHandle = null
        activeHandle.value = null
        stateJob?.cancel()
        workScope.cancel()
        if (handle != null) {
            closeScope.launch { runCatching { handle.close() } }
        }
    }

    private fun onHandle(action: suspend (FeedScreenHandle) -> Unit) {
        if (closed) return
        val handle = activeHandle.value ?: return
        workScope.launch {
            runCatching { action(handle) }
        }
    }

    private fun feedUiState(
        handle: FeedState?,
        localState: LocalFeedState,
        networkNow: NetworkState,
        request: FeedRequest?
    ): FeedUiState {
        val footer = when {
            networkNow != NetworkState.READY -> FooterState.Blocked(networkNow)
            handle != null -> handle.footer
            else -> FooterState.None
        }
        val firstLoad = when {
            handle == null -> FeedFirstLoad.WAITING
            handle.loadedCount > 0 -> FeedFirstLoad.READY
            localState.pagingSeen && handle.totalVisible == 0 && !localState.syncing ->
                FeedFirstLoad.EMPTY

            handle.totalVisible > 0 && handle.loadedCount == 0 -> FeedFirstLoad.WAITING
            else -> FeedFirstLoad.WAITING
        }
        val progress = localState.progress
        val fraction = when {
            progress == null -> 0f
            progress.total > 0 -> (progress.done.toFloat() / progress.total).coerceIn(0f, 1f)
            progress.finished -> 1f
            else -> 0f
        }
        return FeedUiState(
            slot = handle?.slot ?: request?.slot ?: "",
            screen = handle?.screen ?: request?.screen ?: FeedScreen.HOME,
            language = handle?.language ?: request?.language ?: "",
            footer = footer,
            footerAction = footerActionFor(footer),
            newStoriesCount = handle?.newStoriesCount ?: 0,
            heldCount = handle?.heldCount ?: 0,
            heldLimitReached = handle?.heldLimitReached ?: false,
            savedMode = handle?.savedMode ?: false,
            refreshing = localState.refreshing,
            refreshFailed = localState.refreshFailed,
            syncing = localState.syncing,
            progress = progress,
            progressFraction = fraction,
            dividerPosition = handle?.dividerPosition,
            restorePosition = handle?.restorePosition ?: 0,
            restoreStoryId = handle?.restoreStoryId,
            firstLoad = firstLoad,
            totalVisible = handle?.totalVisible ?: 0,
            loadedCount = handle?.loadedCount ?: 0,
            atTop = handle?.atTop ?: true,
            blocked = (handle?.blocked ?: false) || networkNow != NetworkState.READY,
            network = networkNow,
            canShowSaved = networkNow != NetworkState.READY ||
                (handle?.canShowSaved ?: false) ||
                (handle?.savedMode ?: false),
            displayIds = handle?.displayIds ?: emptySet(),
            hideRead = handle?.hideRead ?: false,
            session = handle?.session,
            closed = localState.closed || (handle?.closed ?: false)
        )
    }
}
