package xyz.navinda.ceylonnews.ingest.net

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import xyz.navinda.ceylonnews.ingest.engine.Lane

/**
 * Polite request admission for one process. Four requests run at once, two per
 * host scope, with the last slot kept for Tap and Scroll. A waiting higher lane is
 * never passed by a lower one.
 */
class RequestScheduler(
    private val globalLimit: Int = DEFAULT_GLOBAL_LIMIT,
    private val perHostLimit: Int = DEFAULT_PER_HOST_LIMIT,
    private val nowMillis: () -> Long = { System.nanoTime() / 1_000_000L },
    private val wait: suspend (Long) -> Unit = { delay(it) }
) {
    private val mutex = Mutex()
    private val waiters = mutableListOf<Waiter>()
    private val hosts = mutableMapOf<HostScope, HostState>()
    private var activeTotal = 0
    private var activeLowerPriority = 0
    private var nextSequence = 0L
    private var signal = CompletableDeferred<Unit>()

    init {
        require(globalLimit >= 1) { "globalLimit must be positive" }
        require(perHostLimit >= 1) { "perHostLimit must be positive" }
    }

    suspend fun <T> withPermit(
        scope: HostScope,
        lane: Lane,
        extraDelayMillis: Long = 0,
        block: suspend () -> T
    ): T = withPermit(scope, LaneRequest(lane), extraDelayMillis, block)

    internal suspend fun <T> withPermit(
        scope: HostScope,
        laneRequest: LaneRequest,
        extraDelayMillis: Long = 0,
        block: suspend () -> T
    ): T {
        val waiter = Waiter(
            scope = scope,
            laneRequest = laneRequest,
            extraDelayMillis = extraDelayMillis.coerceAtLeast(0)
        )
        mutex.withLock {
            waiter.sequence = nextSequence++
            waiters += waiter
            scheduleLocked()
        }
        try {
            while (true) {
                val pending = mutex.withLock {
                    scheduleLocked()
                    if (waiter.granted) return@withLock null
                    Pending(signal, nextDelayLocked())
                }
                pending ?: break
                if (pending.delayMillis == null) {
                    pending.signal.await()
                } else {
                    awaitSignalOrWait(pending.signal, pending.delayMillis)
                }
            }
            return block()
        } finally {
            withContext(NonCancellable) {
                mutex.withLock {
                    if (waiter.granted) {
                        releaseLocked(waiter)
                    } else {
                        waiters -= waiter
                    }
                    signalAllLocked()
                }
            }
        }
    }

    internal suspend fun raiseLane(laneRequest: LaneRequest, lane: Lane) {
        mutex.withLock {
            if (lane.ordinal >= laneRequest.lane.ordinal) return
            laneRequest.lane = lane
            scheduleLocked()
            signalAllLocked()
        }
    }

    private fun scheduleLocked() {
        var changed = false
        val blockedHosts = mutableMapOf<HostScope, Int>()
        val ordered = waiters.sortedWith(
            compareBy<Waiter> { it.lane.ordinal }.thenBy { it.sequence }
        )
        ordered.forEach { waiter ->
            if (waiter.granted) return@forEach
            val host = hosts.computeIfAbsent(waiter.scope) { HostState() }
            if (!slotsAvailable(waiter.lane, host)) return@forEach
            val now = nowMillis()
            val readiness = readiness(waiter, host, now)
            val blockedByHigher = blockedHosts[waiter.scope]
                ?.let { waiter.lane.ordinal > it } ?: false
            if (blockedByHigher) return@forEach
            if (now < readiness.startAt) {
                val currentBlocked = blockedHosts[waiter.scope]
                if (currentBlocked == null || waiter.lane.ordinal < currentBlocked) {
                    blockedHosts[waiter.scope] = waiter.lane.ordinal
                }
                return@forEach
            }
            grantLocked(waiter, host, readiness, now)
            changed = true
        }
        if (changed) signalAllLocked()
    }

    private fun slotsAvailable(lane: Lane, host: HostState): Boolean {
        if (activeTotal >= globalLimit) return false
        if (host.active >= perHostLimit) return false
        if (!lane.isForeground() && activeLowerPriority >= globalLimit - 1) return false
        return true
    }

    private fun readiness(waiter: Waiter, host: HostState, now: Long): Readiness {
        val restoreAt = host.tapBypassRestoreAtMillis
        if (!host.tapBypassAvailable && restoreAt != null && now >= restoreAt) {
            host.tapBypassAvailable = true
            host.tapBypassRestoreAtMillis = null
        }
        val baseGap = laneGapMillis(waiter.lane)
        val gapWithExtras = maxOf(baseGap, waiter.extraDelayMillis)
        val last = host.lastStartAtMillis
        if (last == null) return Readiness(now, usedBypass = false, fullDelayMillis = gapWithExtras)
        val normalStartAt = last + gapWithExtras
        val bypassAllowed = waiter.lane == Lane.TAP &&
            host.tapBypassAvailable && waiter.extraDelayMillis > baseGap
        if (bypassAllowed) {
            val earlyStartAt = last + baseGap
            if (now < normalStartAt) {
                return Readiness(earlyStartAt, usedBypass = true, fullDelayMillis = gapWithExtras)
            }
        }
        return Readiness(normalStartAt, usedBypass = false, fullDelayMillis = gapWithExtras)
    }

    private fun grantLocked(
        waiter: Waiter,
        host: HostState,
        readiness: Readiness,
        now: Long
    ) {
        waiter.granted = true
        waiters -= waiter
        activeTotal++
        waiter.usesLowerSlot = !waiter.lane.isForeground()
        if (waiter.usesLowerSlot) activeLowerPriority++
        host.active++
        host.lastStartAtMillis = now
        if (readiness.usedBypass) {
            host.tapBypassAvailable = false
            host.tapBypassRestoreAtMillis = now + readiness.fullDelayMillis
        }
        waiter.grantedSignal.complete(Unit)
    }

    private fun releaseLocked(waiter: Waiter) {
        activeTotal--
        // The lane may have been raised since the slot was given, so the slot decides.
        if (waiter.usesLowerSlot) activeLowerPriority--
        hosts[waiter.scope]?.let { it.active = (it.active - 1).coerceAtLeast(0) }
    }

    private fun nextDelayLocked(): Long? {
        if (activeTotal >= globalLimit) return null
        val now = nowMillis()
        val eligible = waiters.filter { waiter ->
            if (waiter.granted) return@filter false
            val hostActive = hosts[waiter.scope]?.active ?: 0
            if (hostActive >= perHostLimit) return@filter false
            if (!waiter.lane.isForeground() && activeLowerPriority >= globalLimit - 1) {
                return@filter false
            }
            true
        }
        val highest = eligible.minByOrNull { it.lane.ordinal } ?: return null
        var best: Long? = null
        eligible.forEach { waiter ->
            if (waiter.lane.ordinal > highest.lane.ordinal) return@forEach
            val host = hosts[waiter.scope]
            val startAt = if (host == null) {
                now
            } else {
                readiness(waiter, host, now).startAt
            }
            val delayMillis = (startAt - now).coerceAtLeast(0)
            if (best == null || delayMillis < best) best = delayMillis
        }
        return best
    }

    private suspend fun awaitSignalOrWait(signal: CompletableDeferred<Unit>, delayMillis: Long) {
        if (delayMillis <= 0) return
        coroutineScope {
            val timer = launch { wait(delayMillis) }
            try {
                select<Unit> {
                    signal.onAwait { }
                    timer.onJoin { }
                }
            } finally {
                timer.cancel()
            }
        }
    }

    private fun signalAllLocked() {
        signal.complete(Unit)
        signal = CompletableDeferred()
    }

    private fun Lane.isForeground(): Boolean = this == Lane.TAP || this == Lane.SCROLL

    private fun laneGapMillis(lane: Lane): Long = when (lane) {
        Lane.TAP -> 500L
        Lane.SCROLL -> 1_000L
        Lane.REFRESH -> 2_000L
        Lane.BACKGROUND -> 5_000L
    }

    internal class LaneRequest(initialLane: Lane) {
        @Volatile
        internal var lane: Lane = initialLane
    }

    private data class Waiter(
        val scope: HostScope,
        val laneRequest: LaneRequest,
        val extraDelayMillis: Long,
        var sequence: Long = 0L,
        val grantedSignal: CompletableDeferred<Unit> = CompletableDeferred(),
        var granted: Boolean = false,
        /** Whether this request was counted against the slots left to lower lanes. */
        var usesLowerSlot: Boolean = false
    ) {
        val lane: Lane get() = laneRequest.lane
    }

    private data class Pending(val signal: CompletableDeferred<Unit>, val delayMillis: Long?)

    private data class Readiness(
        val startAt: Long,
        val usedBypass: Boolean,
        val fullDelayMillis: Long
    )

    private class HostState(
        var active: Int = 0,
        var lastStartAtMillis: Long? = null,
        var tapBypassAvailable: Boolean = true,
        var tapBypassRestoreAtMillis: Long? = null
    )

    private companion object {
        const val DEFAULT_GLOBAL_LIMIT = 4
        const val DEFAULT_PER_HOST_LIMIT = 2
    }
}
