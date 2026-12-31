package xyz.navinda.ceylonnews.ingest.timeline

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Keeps one step at a time for a pipeline, across every walk in the process. Two
 * screens reading the same source therefore take turns instead of writing over each
 * other's coverage.
 */
class PipelineGate {
    private val mutex = Mutex()
    private val locks = mutableMapOf<String, Mutex>()

    suspend fun <T> step(pipelineId: String, block: suspend () -> T): T {
        val lock = mutex.withLock { locks.getOrPut(pipelineId) { Mutex() } }
        return lock.withLock { block() }
    }

    companion object {
        /** The gate every walk uses unless a test supplies its own. */
        val shared: PipelineGate = PipelineGate()
    }
}
