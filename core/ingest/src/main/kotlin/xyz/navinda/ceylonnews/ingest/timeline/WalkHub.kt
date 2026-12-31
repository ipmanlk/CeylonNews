package xyz.navinda.ceylonnews.ingest.timeline

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Runs one walk for each key and lets later callers wait on it. A caller that leaves
 * does not cancel the walk while another caller still waits, and pages that finished
 * are saved before any cancellation reaches them.
 */
class WalkHub(private val scope: CoroutineScope, private val walker: LoadOlderWalker) {
    private val mutex = Mutex()
    private val running = mutableMapOf<String, SharedWalk>()

    suspend fun load(request: WalkRequest): WalkOutcome {
        val key = request.key ?: defaultKey(request)
        val shared = mutex.withLock {
            val existing = running[key]
            if (existing != null) {
                existing.waiters++
                existing
            } else {
                val job = scope.async { walker.loadOlder(request) }
                SharedWalk(job).also { running[key] = it }
            }
        }
        try {
            return shared.job.await()
        } finally {
            withContext(NonCancellable) {
                mutex.withLock {
                    shared.waiters--
                    if (shared.waiters <= 0) {
                        if (shared.job.isActive) shared.job.cancel()
                        shared.job.join()
                        if (running[key] === shared) running.remove(key)
                    }
                }
            }
        }
    }

    private fun defaultKey(request: WalkRequest): String {
        val sources = request.sources.map { it.id }.sorted().joinToString(",")
        return "screen=${request.screen};sources=$sources;horizon=${request.session.horizon};" +
            "snapshot=${request.session.snapshotRow};held=${request.session.held.size};" +
            "read=${request.session.readBefore};hide=${request.hideRead}"
    }
}

private class SharedWalk(val job: Deferred<WalkOutcome>) {
    var waiters: Int = 1
}
