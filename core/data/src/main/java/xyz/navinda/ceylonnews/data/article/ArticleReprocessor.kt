package xyz.navinda.ceylonnews.data.article

import java.time.Instant
import xyz.navinda.ceylonnews.data.catalog.CatalogPipeline
import xyz.navinda.ceylonnews.data.store.ReprocessRow
import xyz.navinda.ceylonnews.ingest.engine.ArticleResult
import xyz.navinda.ceylonnews.ingest.recipe.Recipe

/** Repairs stale bodies from stored raw copies without touching the network. */
internal class ArticleReprocessor(private val service: ArticleService) {
    private val database = service.articleDatabase
    private val articles = database.articleDao()
    private val content = database.articleContentDao()
    private val operations = service.operations
    private val clock = service.currentTime

    private data class Candidate(
        val meta: ReprocessRow,
        val pipeline: CatalogPipeline,
        val recipe: Recipe
    )

    suspend fun run(limit: Int): ReprocessReport {
        if (limit <= 0) return ReprocessReport()
        val state = service.catalogState()
        val eligible = mutableListOf<Candidate>()
        for (meta in content.reprocessRows()) {
            val pipeline = state.pipeline(meta.pipelineId) ?: continue
            val recipe = pipeline.recipe ?: continue
            val hash = pipeline.hashes?.article ?: continue
            if (meta.articleHash == hash || meta.failedHash == hash) continue
            eligible += Candidate(meta, pipeline, recipe)
        }
        val byId = eligible.associateBy { it.meta.articleId }
        val ordered = mutableListOf<Candidate>()
        for (articleId in service.openArticleIds()) {
            byId[articleId]?.let { ordered += it }
        }
        val seen = ordered.map { it.meta.articleRow }.toMutableSet()
        for (candidate in eligible) {
            if (candidate.meta.saved != 0 && seen.add(candidate.meta.articleRow)) {
                ordered += candidate
            }
        }
        for (candidate in eligible) {
            if (candidate.meta.saved == 0 && seen.add(candidate.meta.articleRow)) {
                ordered += candidate
            }
        }
        var processed = 0
        var repaired = 0
        var rejected = 0
        var failed = 0
        var staleCount = 0
        var skipped = 0
        for (candidate in ordered.take(limit)) {
            val row = articles.byRowId(candidate.meta.articleRow)
            if (row == null) {
                skipped++
                continue
            }
            val body = content.bodyFor(row.rowId)
            if (body == null || !isBodyStale(body, candidate.pipeline)) {
                skipped++
                continue
            }
            val raw = content.rawFor(row.rowId)?.let { service.rawCopies.load(it) }
            if (raw == null) {
                skipped++
                continue
            }
            processed++
            val result = operations.processStored(candidate.recipe, raw)
            val now = Instant.ofEpochMilli(clock.nowMillis())
            if (result is ArticleResult.Success && result.failure == null) {
                val outcome = operations.handleSuccess(
                    row = row,
                    recipe = candidate.recipe,
                    pipeline = candidate.pipeline,
                    generation = candidate.pipeline.generation,
                    result = result,
                    raw = raw,
                    rawFresh = false,
                    now = now,
                    track = false,
                    countCatalog = false
                )
                when {
                    outcome.stale -> staleCount++
                    outcome.status == SaveStatus.ACCEPTED -> repaired++
                    else -> rejected++
                }
            } else {
                val hash = candidate.pipeline.hashes?.article ?: continue
                val marked = service.persister.markRawFailed(
                    row = row,
                    pipeline = candidate.pipeline,
                    generation = candidate.pipeline.generation,
                    hash = hash
                )
                if (marked == SaveStatus.STALE) staleCount++ else failed++
            }
        }
        return ReprocessReport(
            processed = processed,
            repaired = repaired,
            rejected = rejected,
            failed = failed,
            stale = staleCount,
            skipped = skipped
        )
    }
}
