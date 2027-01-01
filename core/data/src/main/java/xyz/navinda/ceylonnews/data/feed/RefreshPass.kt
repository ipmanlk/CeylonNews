package xyz.navinda.ceylonnews.data.feed

import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import xyz.navinda.ceylonnews.data.catalog.CatalogPipeline
import xyz.navinda.ceylonnews.data.store.PipelineEntity

/** How many pipelines may fetch at the same time in one pass. */
private const val FOREGROUND_PARALLEL_PIPELINES = 6
private const val BACKGROUND_PARALLEL_PIPELINES = 4

/**
 * The pipelines being fetched by any pass. The first start and an open screen can ask for
 * the same refresh together, and a publisher must be asked only once.
 */
internal class PipelinesInFlight {
    private val running = ConcurrentHashMap<String, CompletableDeferred<Unit>>()

    /** Runs [work] once no other pass is fetching [pipelineId], and says if it waited. */
    suspend fun <T> alone(pipelineId: String, work: suspend (waited: Boolean) -> T): T {
        val mine = CompletableDeferred<Unit>()
        var waited = false
        while (true) {
            val other = running.putIfAbsent(pipelineId, mine) ?: break
            waited = true
            other.await()
        }
        try {
            return work(waited)
        } finally {
            running.remove(pipelineId)
            mine.complete(Unit)
        }
    }
}

/**
 * Runs one refresh pass over the pipelines that are due, a few at a time. A pipeline
 * whose write ran the budget out stops the ones that have not started yet, while the
 * pipelines already fetching finish and report their own outcome.
 */
internal class RefreshPass(
    private val publisher: RefreshProgressPublisher,
    private val inFlight: PipelinesInFlight,
    private val now: Instant,
    private val deadline: Long,
    private val total: Int,
    private val request: RefreshRequest
) {
    private val stopped = AtomicBoolean(false)
    private val started = AtomicInteger()

    /** Runs every eligible pipeline and answers each one's outcome in its own order. */
    suspend fun run(
        eligible: List<CatalogPipeline>,
        rowOf: suspend (String) -> PipelineEntity?,
        work: suspend (CatalogPipeline, PipelineEntity, Int) -> PipelineResult
    ): List<Pair<CatalogPipeline, PipelineResult>> = coroutineScope {
        val permits = Semaphore(
            if (request.foreground) FOREGROUND_PARALLEL_PIPELINES else BACKGROUND_PARALLEL_PIPELINES
        )
        eligible.map { pipeline ->
            async(Dispatchers.IO) {
                try {
                    permits.withPermit {
                        inFlight.alone(pipeline.id) { waited ->
                            // The row is read now, because another pass may have just fetched it.
                            val row = if (waited && request.force) null else rowOf(pipeline.id)
                            start(pipeline, row, work)
                        }
                    }
                } finally {
                    publisher.pipelineAnswered()
                }
            }
        }.awaitAll()
    }

    private suspend fun start(
        pipeline: CatalogPipeline,
        row: PipelineEntity?,
        work: suspend (CatalogPipeline, PipelineEntity, Int) -> PipelineResult
    ): Pair<CatalogPipeline, PipelineResult> {
        val skip = PipelineResult.Skipped("skipped")
        if (stopped.get() || row == null) return pipeline to skip
        if (System.nanoTime() > deadline) return pipeline to skip
        if (row.pausedUntil != null && row.pausedUntil > now.toEpochMilli()) {
            return pipeline to skip
        }
        if (!request.force && row.nextDueAt != null && row.nextDueAt > now.toEpochMilli()) {
            return pipeline to skip
        }
        val done = started.getAndIncrement()
        publisher.publish(
            RefreshProgress(
                phase = RefreshPhase.FETCHING,
                done = done,
                total = total,
                pipelineId = pipeline.id,
                sourceName = pipeline.sourceName
            )
        )
        val outcome = work(pipeline, row, done)
        if (outcome is PipelineResult.Failed && outcome.exhausted) stopped.set(true)
        return pipeline to outcome
    }
}
