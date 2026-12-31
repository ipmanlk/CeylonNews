package xyz.navinda.ceylonnews.data.diagnostics

import javax.inject.Inject
import xyz.navinda.ceylonnews.data.catalog.CatalogPipeline
import xyz.navinda.ceylonnews.data.catalog.CatalogStore
import xyz.navinda.ceylonnews.data.health.SourceHealthRules
import xyz.navinda.ceylonnews.data.store.ExtractorCountRow
import xyz.navinda.ceylonnews.data.store.NewsDatabase
import xyz.navinda.ceylonnews.data.store.PipelineEntity
import xyz.navinda.ceylonnews.data.store.RejectionCountRow
import xyz.navinda.ceylonnews.data.time.Clock

/**
 * Collects the support report and the source health list from the new database. It reads
 * only counts, reasons, dates and coverage bounds; article text, addresses and the
 * reader's saved or read state are never selected.
 */
class SourceDiagnostics internal constructor(
    private val database: NewsDatabase,
    private val catalog: CatalogStore,
    private val clock: Clock,
    private val held: HeldStoryCounts,
    private val browsers: BrowserRequestCounts,
    private val renders: BrowserRenderCounts = BrowserRenderCounts.None
) {
    @Inject
    constructor(
        database: NewsDatabase,
        catalog: CatalogStore,
        clock: Clock,
        browsers: BrowserRequestCounts,
        renders: BrowserRenderCounts = BrowserRenderCounts.None
    ) : this(
        database,
        catalog,
        clock,
        HeldStoryCounts.None,
        browsers,
        renders
    )

    /** The report as it stands now. [appOpen] is false only for a background report. */
    suspend fun snapshot(
        appOpen: Boolean,
        userIntervalMinutes: Int,
        enabledPipelineIds: Set<String>,
        nowMillis: Long = clock.nowMillis()
    ): DiagnosticsReportData {
        val state = catalog.state.value ?: catalog.load()
        val row = database.catalogStateDao().read()
        val rows = database.pipelineDao().all().associateBy { it.id }
        val recipeRows = database.recipeStateDao().all().associateBy { it.pipelineId }
        val pausedHosts = database.diagnosticsDao().pausedHosts(nowMillis).map {
            it.host.lowercase()
        }
        val extractors = database.diagnosticsDao().extractorCounts()
            .groupBy { it.pipelineId }
        val rejections = database.diagnosticsDao().rejectionCounts()
            .groupBy { it.pipelineId }
        val dateSamples = database.diagnosticsDao().dateSamples(DATE_SAMPLES).map { sample ->
            DateSample(
                pipelineId = sample.pipelineId.orEmpty(),
                raw = sample.timeRaw,
                status = sample.timeStatus,
                origin = sample.timeSource
            )
        }
        val pipelines = state.pipelines
            .sortedWith(compareBy({ it.sourceName.lowercase() }, { it.sourceId }, { it.language }))
            .map { pipeline ->
                pipelineReport(
                    pipeline = pipeline,
                    row = rows[pipeline.id],
                    undoneIn = recipeRows[pipeline.id]?.undoneIn,
                    enabled = pipeline.id in enabledPipelineIds,
                    nowMillis = nowMillis,
                    appOpen = appOpen,
                    userIntervalMinutes = userIntervalMinutes,
                    policyMinutes = state.policy.minRefreshMinutes,
                    pausedHosts = pausedHosts,
                    extractors = extractors[pipeline.id].orEmpty(),
                    rejections = rejections[pipeline.id].orEmpty()
                )
            }
        return DiagnosticsReportData(
            generatedAtMillis = nowMillis,
            bundleVersion = state.version,
            packagedVersion = state.packagedVersion,
            downloadedVersion = state.downloadedVersion,
            highestSeen = state.highestSeen,
            lastCheckedAt = row?.checkedAt,
            lastUpdatedAt = row?.updatedAt,
            lastError = DiagnosticsRedaction.message(row?.lastError),
            sourceCount = state.sources.size,
            pipelineCount = pipelines.size,
            pipelines = pipelines,
            dateSamples = dateSamples,
            browserCounts = browsers.counts(),
            pausedHostCount = pausedHosts.size,
            renderCounts = renders.counts()
        )
    }

    private suspend fun pipelineReport(
        pipeline: CatalogPipeline,
        row: PipelineEntity?,
        undoneIn: Int?,
        enabled: Boolean,
        nowMillis: Long,
        appOpen: Boolean,
        userIntervalMinutes: Int,
        policyMinutes: Int,
        pausedHosts: List<String>,
        extractors: List<ExtractorCountRow>,
        rejections: List<RejectionCountRow>
    ): PipelineDiagnostics {
        val reasons = rejections
            .sortedWith(compareByDescending<RejectionCountRow> { it.count }.thenBy { it.reason })
            .map { RejectionReasonCount(it.reason, it.count) }
        val coverage = database.coverageDao().rowsForPipeline(pipeline.id)
        val results = extractors.map { result ->
            ArticleResultCount(extractor = result.extractor, count = result.count)
        }
        val hostPaused = SourceHealthRules.isHostPaused(pipeline.recipe, pausedHosts)
        return PipelineDiagnostics(
            pipelineId = pipeline.id,
            sourceId = pipeline.sourceId,
            sourceName = pipeline.sourceName,
            language = pipeline.language,
            health = SourceHealthRules.state(
                pipeline = pipeline,
                row = row,
                nowMillis = nowMillis,
                appOpen = appOpen,
                userIntervalMinutes = userIntervalMinutes,
                policyMinutes = policyMinutes,
                hostPaused = hostPaused
            ),
            enabled = enabled,
            detail = pipeline.detail,
            recipeVersion = pipeline.supplyVersion,
            goodVersion = pipeline.goodVersion,
            undoneIn = undoneIn,
            lastCheckedAt = row?.lastCheckedAt,
            lastOkAt = row?.lastOkAt,
            failures = row?.failures ?: 0,
            lastFailureKind = row?.failureKind,
            pausedUntil = row?.pausedUntil,
            itemsStored = database.articleDao().countInPipeline(pipeline.id),
            rejectedItems = reasons.sumOf { it.count },
            failedChecks = reasons.filter { it.reason.startsWith("check:") }.sumOf { it.count },
            rejectedReasons = reasons,
            coverageRanges = coverage.size,
            coverageNewestAt = coverage.maxOfOrNull { it.newestAt },
            coverageOldestAt = coverage.minOfOrNull { it.oldestAt },
            heldCount = held.heldFor(pipeline.id),
            articlesWithText = results.sumOf { it.count },
            articleResults = results
        )
    }

    private companion object {
        const val DATE_SAMPLES = 10
    }
}
