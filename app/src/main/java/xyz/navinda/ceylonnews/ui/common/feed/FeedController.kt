package xyz.navinda.ceylonnews.ui.common.feed

import androidx.paging.PagingData
import androidx.paging.cachedIn
import androidx.paging.map
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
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
import kotlinx.coroutines.withContext
import xyz.navinda.ceylonnews.data.feed.FeedRequest
import xyz.navinda.ceylonnews.data.feed.FeedScroll
import xyz.navinda.ceylonnews.data.feed.FeedState
import xyz.navinda.ceylonnews.data.feed.RefreshRequest
import xyz.navinda.ceylonnews.data.feed.toFeedItem
import xyz.navinda.ceylonnews.data.model.FeedItem
import xyz.navinda.ceylonnews.ingest.timeline.FeedScreen
import xyz.navinda.ceylonnews.ingest.timeline.NetworkState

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
    private val closeScope: CoroutineScope,
    private val arrivalWindowMillis: Long = ARRIVAL_WINDOW_MILLIS
) {
    private val workScope =
        CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext[Job]))
    private val local = MutableStateFlow(LocalFeedState(network = network.state.value))
    private val handleState = MutableStateFlow<FeedState?>(null)
    private val activeHandle = MutableStateFlow<FeedScreenHandle?>(null)
    private val desired = MutableStateFlow<FeedRequest?>(null)
    private val releasedTick = MutableStateFlow(0)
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
    private var pausedAtNanos: Long? = null

    private val arrivalPasses = FeedArrivalPasses(
        scope = workScope,
        progress = refresh.progress,
        arrivals = refresh.arrivals,
        handle = { activeHandle.value },
        refreshing = { local.value.refreshing },
        onSyncing = { syncing ->
            local.update {
                when {
                    it.refreshing -> it
                    syncing -> it.copy(syncing = true)
                    else -> it.copy(syncing = false, progress = null)
                }
            }
        },
        onPendingSync = { pendingArrivalSync.set(true) },
        windowMillis = arrivalWindowMillis
    )

    val state: StateFlow<FeedUiState> =
        combine(handleState, local, network.state, releasedTick) { h, l, n, tick ->
            feedUiState(h, l, n, desired.value, tick)
        }
            .stateIn(workScope, SharingStarted.Eagerly, FeedUiState(network = network.state.value))

    @OptIn(ExperimentalCoroutinesApi::class)
    val feed: Flow<PagingData<FeedItem>> =
        activeHandle.flatMapLatest { handle ->
            if (handle == null) {
                flowOf(PagingData.empty())
            } else {
                // Paging data can be collected once, so it is cached before read marks,
                // which change on their own, are laid over it.
                combine(
                    handle.paging.cachedIn(workScope),
                    reads.observeRows()
                ) { paging, readRows ->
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
                val before = local.value.network
                local.update { it.copy(network = current) }
                activeHandle.value?.onNetworkChanged(current)
                val empty = handleState.value?.totalVisible == 0
                if (before != NetworkState.READY && current == NetworkState.READY && empty) {
                    refreshOnOpen()
                }
            }
        }
        workScope.launch {
            refresh.progress.collect { current ->
                if (local.value.refreshing || local.value.syncing) {
                    local.update { it.copy(progress = current) }
                }
            }
        }
        arrivalPasses.start()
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
                if (version == appliedVersion.get()) break
                val current = liveHandle
                val opened: FeedScreenHandle
                if (current == null || current.state.value.slot != request.slot) {
                    if (current != null) {
                        closeScope.launch { runCatching { current.close() } }
                        liveHandle = null
                    }
                    // An open that finishes after this screen closed still has to be given
                    // back, so it is never abandoned part-way.
                    opened = withContext(NonCancellable) {
                        gateway.open(request).also { handle ->
                            if (closed) {
                                closeScope.launch { runCatching { handle.close() } }
                            } else {
                                liveHandle = handle
                            }
                        }
                    }
                    if (closed) return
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

    fun releaseHeld() {
        if (closed) return
        val handle = activeHandle.value
        if (handle == null) {
            releasedTick.update { it + 1 }
            return
        }
        workScope.launch {
            runCatching { handle.releaseHeld() }
            releasedTick.update { it + 1 }
        }
    }

    fun showSaved() = onHandle { it.showSaved() }

    fun syncArrivals() = onHandle { it.syncArrivals() }

    fun onScroll(scroll: FeedScroll) = onHandle { it.onScroll(scroll) }

    fun onPause() {
        pausedAtNanos = System.nanoTime()
        onHandle { it.onPause() }
    }

    /** Returns to the screen, and looks for new stories after a longer absence. */
    fun onResume() {
        val away = pausedAtNanos?.let { System.nanoTime() - it }
        pausedAtNanos = null
        onHandle { it.onResume() }
        if (away != null && away >= REFRESH_AFTER_AWAY_NANOS) refreshOnOpen()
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
                    it.copy(
                        syncing = true,
                        loadFailed = false,
                        progress = refresh.progress.value
                    )
                }
                val pass = arrivalPasses.beginOwn()
                var failed = true
                try {
                    failed = refresh.refresh(
                        refreshRequest(request, foreground = foreground, force = false, networkNow)
                    ).completeFailure
                    arrivalPasses.finishOwn(pass)
                } catch (cancelled: CancellationException) {
                    arrivalPasses.cancelOwn(pass)
                    throw cancelled
                } catch (_: Exception) {
                    arrivalPasses.cancelOwn(pass)
                } finally {
                    local.update {
                        it.copy(syncing = false, loadFailed = failed, progress = null)
                    }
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
                        loadFailed = false,
                        progress = refresh.progress.value
                    )
                }
                arrivalPasses.beginPull()
                var failed = false
                try {
                    val report = refresh.refresh(
                        refreshRequest(request, foreground = true, force = true, networkNow)
                    )
                    failed = report.completeFailure
                } catch (cancelled: CancellationException) {
                    arrivalPasses.endPull()
                    throw cancelled
                } catch (_: Exception) {
                    failed = true
                } finally {
                    local.update { it.copy(refreshing = false, progress = null) }
                }
                if (failed) {
                    arrivalPasses.endPull()
                    local.update { it.copy(refreshFailed = true, loadFailed = true) }
                    return@withLock
                }
                activeHandle.value?.pullRefresh()
                arrivalPasses.endPull()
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
            request.screen == FeedScreen.SOURCE ->
                request.sourceId
                    ?.takeIf { it.isNotBlank() }
                    ?.let { setOf(it) }

            request.selectedSources != null ->
                request.selectedSources
                    ?.filter { it.isNotBlank() }
                    ?.toSet()
                    ?.takeIf { it.isNotEmpty() }

            else -> null
        }
        return RefreshRequest(language, sourceIds, foreground, force, networkNow)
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

    private companion object {
        const val ARRIVAL_WINDOW_MILLIS = 8_000L
        const val REFRESH_AFTER_AWAY_NANOS = 5L * 60 * 1_000_000_000L
    }
}
