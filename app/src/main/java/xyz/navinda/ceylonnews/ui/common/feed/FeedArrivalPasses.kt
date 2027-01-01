package xyz.navinda.ceylonnews.ui.common.feed

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import xyz.navinda.ceylonnews.data.feed.RefreshPhase
import xyz.navinda.ceylonnews.data.feed.RefreshProgress

private const val FIRST_LOAD_CAP_MILLIS = 12_000L

/**
 * Publishes arrivals at most twice per refresh pass, whichever controller started it: once
 * when the pass finishes or when the window elapses, whichever is first, and once more at
 * the end when the pass outlived the window.
 *
 * The first load is the one exception to holding: when nothing was stored at the window, the
 * next story saved by any source reveals the list at once. A pass that ends with nothing
 * still ends, so the empty or error state appears without waiting for the window.
 */
internal class FeedArrivalPasses(
    private val scope: CoroutineScope,
    private val progress: Flow<RefreshProgress>,
    private val arrivals: Flow<Unit>,
    private val handle: () -> FeedScreenHandle?,
    private val refreshing: () -> Boolean,
    private val onSyncing: (Boolean) -> Unit,
    private val onPendingSync: () -> Unit,
    private val windowMillis: Long
) {
    private val lock = Mutex()
    private var pass: ArrivalPass? = null
    private var pullRefreshing = false

    /** Starts following the shared progress flow. */
    fun start() {
        scope.launch { track() }
    }

    /** Marks the beginning of a pass this controller owns, before the refresh call. */
    suspend fun beginOwn(): ArrivalPass = lock.withLock {
        pass?.let { previous ->
            if (previous.active) endPassLocked(previous)
        }
        val next = ArrivalPass(owned = true)
        pass = next
        next.timer = scope.launch {
            awaitWindow()
            onWindowReached(next)
        }
        next
    }

    /** Ends a pass this controller owns: publishes once at the end and stops tracking. */
    suspend fun finishOwn(target: ArrivalPass) {
        lock.withLock {
            if (pass === target && target.active) {
                endPassLocked(target)
                if (!refreshing()) publishLocked()
            }
        }
        onSyncing(false)
    }

    /** Drops a pass this controller owns without publishing, for a cancelled or failed pass. */
    suspend fun cancelOwn(target: ArrivalPass) {
        lock.withLock {
            if (pass === target && target.active) endPassLocked(target)
        }
    }

    /** Stops any shared pass from publishing while a pull to refresh runs its own pass. */
    suspend fun beginPull() {
        pullRefreshing = true
        lock.withLock {
            pass?.let { current ->
                if (current.active) endPassLocked(current)
            }
        }
    }

    /** Lets shared passes be tracked again after a pull to refresh finished. */
    fun endPull() {
        pullRefreshing = false
    }

    private suspend fun track() {
        progress
            .distinctUntilChanged()
            .collect { update ->
                if (pullRefreshing) return@collect
                when {
                    update.active && update.phase == RefreshPhase.STARTING -> startShared()

                    update.active -> {
                        ensureShared()
                        revealAtAnsweredThreshold(update)
                    }

                    update.finished -> finishShared()
                }
            }
    }

    private suspend fun startShared() {
        lock.withLock {
            val current = pass
            if (current != null && current.active && current.owned && current.awaitingStart) {
                current.awaitingStart = false
                return@withLock
            }
            if (current != null && current.active) {
                endPassLocked(current)
                if (!refreshing()) publishLocked()
            }
            beginLocked(owned = false)
        }
        onSyncing(true)
    }

    private suspend fun ensureShared() {
        var began = false
        lock.withLock {
            val current = pass
            if (current == null || !current.active) {
                beginLocked(owned = false)
                began = true
            } else if (current.owned && current.awaitingStart) {
                current.awaitingStart = false
            }
        }
        if (began) onSyncing(true)
    }

    private suspend fun finishShared() {
        lock.withLock {
            val current = pass ?: return@withLock
            if (!current.active) return@withLock
            endPassLocked(current)
            if (!refreshing()) publishLocked()
        }
        onSyncing(false)
    }

    private fun beginLocked(owned: Boolean) {
        val next = ArrivalPass(owned = owned)
        pass = next
        next.timer = scope.launch {
            awaitWindow()
            onWindowReached(next)
        }
    }

    /** Waits out the window; an empty feed waits longer, so it opens on more sources. */
    private suspend fun awaitWindow() {
        delay(windowMillis)
        if (hasNoStories()) delay((FIRST_LOAD_CAP_MILLIS - windowMillis).coerceAtLeast(0))
    }

    /** Opens an empty feed once most of the pass's sources have answered. */
    private suspend fun revealAtAnsweredThreshold(update: RefreshProgress) {
        if (update.total <= 0 || update.answered * 5 < update.total * 3) return
        lock.withLock {
            val target = pass ?: return@withLock
            if (!target.active || target.firstPublished || !hasNoStories()) return@withLock
            val current = handle() ?: return@withLock
            publishLocked()
            if (current.state.value.totalVisible > 0) target.firstPublished = true
        }
    }

    private fun hasNoStories(): Boolean = (handle()?.state?.value?.totalVisible ?: 0) == 0

    private suspend fun onWindowReached(target: ArrivalPass) {
        var watch = false
        lock.withLock {
            if (pass !== target || !target.active) return@withLock
            target.atWindow = true
            if (target.firstPublished || refreshing()) return@withLock
            val current = handle()
            if (current == null) {
                onPendingSync()
                target.firstPublished = true
                return@withLock
            }
            publishLocked()
            if (current.state.value.totalVisible > 0) {
                target.firstPublished = true
                return@withLock
            }
            // Nothing is stored yet: reveal as soon as the first source saves stories.
            watch = true
        }
        if (!watch) return
        val watcher = scope.launch {
            runCatching {
                arrivals.first { revealArrival(target) }
            }
        }
        lock.withLock {
            if (pass === target && target.active && !target.firstPublished) {
                target.watcher = watcher
            } else {
                watcher.cancel()
            }
        }
    }

    private suspend fun revealArrival(target: ArrivalPass): Boolean = lock.withLock {
        if (pass !== target || !target.active) return@withLock true
        if (target.firstPublished) return@withLock true
        val current = handle() ?: return@withLock false
        publishLocked()
        val revealed = current.state.value.totalVisible > 0
        if (revealed) target.firstPublished = true
        revealed
    }

    private suspend fun publishLocked() {
        if (refreshing()) return
        val current = handle()
        if (current == null) {
            onPendingSync()
            return
        }
        runCatching { current.syncArrivals() }
    }

    private fun endPassLocked(current: ArrivalPass) {
        current.active = false
        current.timer?.cancel()
        current.watcher?.cancel()
        current.timer = null
        current.watcher = null
    }
}

/** One refresh pass's arrival publishing state. */
internal class ArrivalPass(val owned: Boolean) {
    var active: Boolean = true
    var awaitingStart: Boolean = owned
    var atWindow: Boolean = false
    var firstPublished: Boolean = false
    var timer: Job? = null
    var watcher: Job? = null
}
