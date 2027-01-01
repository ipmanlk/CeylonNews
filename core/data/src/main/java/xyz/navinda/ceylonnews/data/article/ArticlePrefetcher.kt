package xyz.navinda.ceylonnews.data.article

import java.time.Instant
import xyz.navinda.ceylonnews.data.catalog.CatalogPipeline
import xyz.navinda.ceylonnews.data.settings.UserSettings
import xyz.navinda.ceylonnews.ingest.engine.ArticleResult
import xyz.navinda.ceylonnews.ingest.engine.FailureKind
import xyz.navinda.ceylonnews.ingest.engine.Lane
import xyz.navinda.ceylonnews.ingest.engine.RawArticle
import xyz.navinda.ceylonnews.ingest.net.RunBudget
import xyz.navinda.ceylonnews.ingest.recipe.ArticleAs
import xyz.navinda.ceylonnews.ingest.recipe.Recipe
import xyz.navinda.ceylonnews.ingest.timeline.NetworkState

/** Prefetches missing bodies for the newest stories the reader's selected sources offer. */
internal class ArticlePrefetcher(private val service: ArticleService) {
    private val database = service.articleDatabase
    private val articles = database.articleDao()
    private val content = database.articleContentDao()
    private val operations = service.operations
    private val clock = service.currentTime
    private val limits = service.prefetchLimits

    suspend fun run(environment: PrefetchEnvironment): ArticlePrefetchReport {
        val settings = service.articleSettings()
        val state = service.catalogState()
        val reasons = gateReasons(environment, settings, state.policy.prefetch).toMutableList()
        if (reasons.isNotEmpty()) {
            return ArticlePrefetchReport(stopped = true, reasons = reasons)
        }
        val startEpoch = service.currentEpoch()
        val nowMillis = clock.nowMillis()
        val now = Instant.ofEpochMilli(nowMillis)
        val byteLimit = limits.bytes(environment.foreground).coerceAtLeast(0)
        val budget = RunBudget(Int.MAX_VALUE, byteLimit)
        val reads = articles.pipelineReadCounts().associate { it.pipelineId to it.reads }
        val selected = selectedPipelines(state.pipelines, settings, state.recommended, reads)
        var considered = 0
        var fetched = 0
        var stored = 0
        var skipped = 0
        var failed = 0
        var usedBytes = 0L
        var stopped = false

        for (pipeline in selected) {
            if (stopped || fetched >= limits.maxPerRun) break
            val recipe = pipeline.recipe ?: continue
            val cap = capFor(recipe)
            if (cap <= 0) continue
            val rows = articles.newestNonHistory(pipeline.id, cap)
            for (row in rows) {
                if (stopped || fetched >= limits.maxPerRun) break
                if (service.currentEpoch() != startEpoch) {
                    stopped = true
                    reasons += "app_needs_network"
                    break
                }
                if (service.networkState() != NetworkState.READY) {
                    stopped = true
                    reasons += "offline"
                    break
                }
                considered++
                if (service.isOpen(row.articleId) ||
                    content.bodyFor(row.rowId) != null ||
                    !operations.canAttempt(row, pipeline, nowMillis) ||
                    operations.waitingForForeground(row, pipeline)
                ) {
                    skipped++
                    continue
                }
                fetched++
                val storedRaw = content.rawFor(row.rowId)?.let { service.rawCopies.load(it) }
                val startBudget = budget.bytesUsed
                var pieceBytes = 0L
                var epochChanged = false
                val applied = operations.fetchAndSave(
                    row = row,
                    recipe = recipe,
                    pipeline = pipeline,
                    generation = pipeline.generation,
                    ref = articleRefFor(row, storedRaw),
                    lane = Lane.BACKGROUND,
                    budget = budget,
                    now = now,
                    track = true,
                    countCatalog = true,
                    beforeSave = { raw ->
                        if (service.currentEpoch() != startEpoch) {
                            epochChanged = true
                            false
                        } else {
                            val delta = budget.bytesUsed - startBudget
                            pieceBytes = maxOf(delta, rawContentSize(raw))
                            usedBytes + pieceBytes <= byteLimit
                        }
                    }
                )
                if (applied.budgetExhausted) {
                    val delta = (budget.bytesUsed - startBudget).coerceAtLeast(0)
                    usedBytes += maxOf(delta, pieceBytes)
                    stopped = true
                    reasons += "byte_budget"
                    break
                }
                usedBytes += pieceBytes
                if (applied.cancelled) {
                    stopped = true
                    reasons += if (epochChanged) "app_needs_network" else "byte_budget"
                    break
                }
                val saved = applied.saved
                if (saved.stale) {
                    stopped = true
                    reasons += "catalog_changed"
                    break
                }
                val result = applied.result
                if (result is ArticleResult.Success && result.failure == null) {
                    if (saved.status == SaveStatus.ACCEPTED) stored++
                } else if (result.problemKind() == FailureKind.NEEDS_FOREGROUND) {
                    skipped++
                } else {
                    failed++
                }
                if (usedBytes >= byteLimit) {
                    stopped = true
                    reasons += "byte_budget"
                    break
                }
            }
        }
        return ArticlePrefetchReport(
            considered = considered,
            fetched = fetched,
            stored = stored,
            skipped = skipped,
            failed = failed,
            bytes = usedBytes,
            stopped = stopped,
            reasons = reasons
        )
    }

    private fun gateReasons(
        environment: PrefetchEnvironment,
        settings: UserSettings,
        policyPrefetch: Boolean
    ): List<String> = buildList {
        if (!settings.preloadArticles) add("preload_off")
        if (!policyPrefetch) add("policy_prefetch_off")
        if (environment.network != NetworkState.READY) add("offline")
        if (environment.dataSaver) add("data_saver")
        if (environment.foreground) {
            if (environment.metered && !settings.allowMobileData) add("mobile_data_off")
        } else {
            if (environment.backgroundRestricted) add("background_restricted")
            if (environment.metered) add("metered")
            if (environment.batteryPercent <= 14 && !environment.charging) add("battery")
        }
        if (environment.availableStorageBytes < limits.minFreeBytes) add("storage")
    }

    private fun selectedPipelines(
        pipelines: List<CatalogPipeline>,
        settings: UserSettings,
        recommended: xyz.navinda.ceylonnews.data.settings.RecommendedSources,
        reads: Map<String, Int>
    ): List<CatalogPipeline> = pipelines
        .filter { pipeline -> pipeline.fetches && allows(pipeline, settings, recommended) }
        .sortedByDescending { pipeline -> reads[pipeline.id] ?: 0 }

    private fun allows(
        pipeline: CatalogPipeline,
        settings: UserSettings,
        recommended: xyz.navinda.ceylonnews.data.settings.RecommendedSources
    ): Boolean {
        if (settings.language != null && pipeline.language != settings.language) return false
        val selected = settings.sourcesFor(pipeline.language, recommended) ?: return true
        return pipeline.sourceId in selected
    }

    private fun capFor(recipe: Recipe): Int {
        val entries = recipe.article.from
        val json = entries.any { it.kind == ArticleAs.JSON && it.fetch != null }
        val inlineFirst = entries.firstOrNull()?.kind == ArticleAs.INLINE
        return if (json || inlineFirst) limits.jsonPerPipeline else limits.perPipeline
    }
}
