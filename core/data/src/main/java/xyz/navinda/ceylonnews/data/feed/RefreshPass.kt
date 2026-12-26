package xyz.navinda.ceylonnews.data.feed

import java.time.Instant
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import xyz.navinda.ceylonnews.data.catalog.CatalogPipeline
import xyz.navinda.ceylonnews.data.store.PipelineEntity

/** How many pipelines may fetch at the same time in one pass. */
private const val PARALLEL_PIPELINES = 4

/**
 * Runs one refresh pass over the pipelines that are due, a few at a time. A pipeline
 * whose write ran the budget out stops the ones that have not started yet, while the
 * pipelines already fetching finish and report their own outcome.
 */
internal class RefreshPass(
    private val publisher: RefreshProgressPublisher,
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
        rows: Map<String, PipelineEntity>,
        work: suspend (CatalogPipeline, PipelineEntity, Int) -> PipelineResult
    ): List<Pair<CatalogPipeline, PipelineResult>> = coroutineScope {
        val permits = Semaphore(PARALLEL_PIPELINES)
        eligible.map { pipeline ->
            async(Dispatchers.IO) {
                permits.withPermit {
                    start(pipeline, rows[pipeline.id], work)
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
