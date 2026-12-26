package xyz.navinda.ceylonnews.data.feed

import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import xyz.navinda.ceylonnews.data.catalog.CatalogPipeline
import xyz.navinda.ceylonnews.data.catalog.CatalogStore
import xyz.navinda.ceylonnews.data.catalog.recordRecipeFailure
import xyz.navinda.ceylonnews.data.catalog.saveIfCurrent
import xyz.navinda.ceylonnews.data.fetch.DailyHistoryGate
import xyz.navinda.ceylonnews.data.fetch.DatabaseDailyHistoryStore
import xyz.navinda.ceylonnews.data.fetch.HISTORY_LIMIT_DETAIL
import xyz.navinda.ceylonnews.data.store.CoverageStore
import xyz.navinda.ceylonnews.data.store.NewsDatabase
import xyz.navinda.ceylonnews.data.store.PipelineEntity
import xyz.navinda.ceylonnews.data.time.Clock
import xyz.navinda.ceylonnews.ingest.engine.FailureKind
import xyz.navinda.ceylonnews.ingest.engine.Lane
import xyz.navinda.ceylonnews.ingest.engine.ListResult
import xyz.navinda.ceylonnews.ingest.engine.ListRunner
import xyz.navinda.ceylonnews.ingest.engine.time.StoryOrigin
import xyz.navinda.ceylonnews.ingest.net.RunBudget
import xyz.navinda.ceylonnews.ingest.recipe.History
import xyz.navinda.ceylonnews.ingest.recipe.Recipe
import xyz.navinda.ceylonnews.ingest.timeline.HistoryStep
import xyz.navinda.ceylonnews.ingest.timeline.ListCoverage
import xyz.navinda.ceylonnews.ingest.timeline.PipelineGate
import xyz.navinda.ceylonnews.ingest.timeline.StepStatus
import xyz.navinda.ceylonnews.ingest.timeline.recordHistory

/** How far back a newest gap may reach and still be worth one history request. */
private const val GAP_WINDOW_HOURS = 48L

private const val BACKOFF_BASE_MINUTES = 15L

private const val BACKOFF_MAX_MINUTES = 360L

/** The health kind for a pipeline that stopped on an exception rather than an answer. */
private const val UNEXPECTED_KIND = "other"

/** One newest answer, with the list the request named rather than the one it reported. */
internal data class LatestAnswer(val target: LatestTarget, val result: ListResult)

/**
 * The work a pipeline's refresh does after its newest answer: walking older pages after
 * a recipe change, filling one gap, and recording a failure with its backoff.
 */
internal class RefreshFollowUps(
    private val lists: ListRunner,
    database: NewsDatabase,
    private val catalog: CatalogStore,
    private val clock: Clock,
    private val gate: PipelineGate,
    private val publisher: RefreshProgressPublisher,
    private val saver: ListSaver
) {
    private val coverage = CoverageStore(database)
    private val pipelines = database.pipelineDao()
    private val historyGate = DailyHistoryGate(DatabaseDailyHistoryStore(database), clock)

    /**
     * Walks as many older pages as the recipe-change recheck still owes. Each finished
     * page is saved with the stories it listed, and the remaining count shrinks by the
     * pages that actually answered.
     */
    suspend fun recheck(
        pipeline: CatalogPipeline,
        recipe: Recipe,
        history: History.Pages,
        remaining: Int,
        budget: RunBudget,
        historyPerDay: Int,
        observedPageSize: Int?
    ): Pair<Int, Boolean> {
        val rules = historyRules(recipe, observedPageSize) ?: return 0 to false
        val host = recipe.site.domains.firstOrNull().orEmpty()
        var left = remaining
        var done = 0
        publisher.publish(
            RefreshProgress(
                phase = RefreshPhase.RECHECK,
                pipelineId = pipeline.id,
                sourceName = pipeline.sourceName
            )
        )
        for (list in history.lists) {
            if (left <= 0) break
            currentCoroutineContext().ensureActive()
            val current = coverage.loadList(pipeline.id, list.id)
            if (current.top == null) continue
            val startedAt = Instant.ofEpochMilli(clock.nowMillis())
            var fetchedPages = 0
            val step = recordHistory(
                coverage = current,
                rules = rules,
                startedAt = startedAt,
                storedAhead = 0,
                requestLimit = left
            ) { cursor ->
                val refused = historyGate.check(host, pipeline.sourceId, historyPerDay)
                if (refused != null) {
                    refused
                } else {
                    lists.history(
                        recipe = recipe,
                        sourceId = pipeline.sourceId,
                        cursor = cursor,
                        lane = Lane.BACKGROUND,
                        listId = list.id,
                        budget = budget,
                        pipelineId = pipeline.id
                    ).also { answer ->
                        if (answer is ListResult.Page) fetchedPages++
                    }
                }
            }
            if (fetchedPages == 0) {
                if (historyLimitReached(step)) break
                continue
            }
            val nextLeft = (left - fetchedPages).coerceAtLeast(0)
            val saved = saveHistoryStep(
                pipeline = pipeline,
                recipe = recipe,
                listId = list.id,
                from = current,
                step = step,
                startedAt = startedAt,
                recheckPages = nextLeft
            )
            if (saved == null) return done to true
            done += fetchedPages
            left = nextLeft
        }
        return done to false
    }

    /** One history request for the newest gap that reaches back under two days. */
    suspend fun fillGap(
        pipeline: CatalogPipeline,
        recipe: Recipe,
        budget: RunBudget,
        now: Instant,
        historyPerDay: Int,
        observedPageSize: Int?
    ): Int {
        val coverageLists = coverage.load(pipeline.id)
        val gap: ListCoverage = newestGap(coverageLists) ?: return 0
        val top = gap.top ?: return 0
        if (top.oldestAt.isBefore(now.minus(Duration.ofHours(GAP_WINDOW_HOURS)))) return 0
        val rules = historyRules(recipe, observedPageSize) ?: return 0
        val host = recipe.site.domains.firstOrNull().orEmpty()
        val refused = historyGate.check(host, pipeline.sourceId, historyPerDay)
        if (refused != null) return 0
        publisher.publish(
            RefreshProgress(
                phase = RefreshPhase.GAP,
                pipelineId = pipeline.id,
                sourceName = pipeline.sourceName
            )
        )
        val startedAt = Instant.ofEpochMilli(clock.nowMillis())
        var fetchedPages = 0
        val step = recordHistory(
            coverage = gap,
            rules = rules,
            startedAt = startedAt,
            storedAhead = 0,
            requestLimit = 1
        ) { cursor ->
            lists.history(
                recipe = recipe,
                sourceId = pipeline.sourceId,
                cursor = cursor,
                lane = Lane.BACKGROUND,
                listId = gap.listId,
                budget = budget,
                pipelineId = pipeline.id
            ).also { answer ->
                if (answer is ListResult.Page) fetchedPages++
            }
        }
        if (fetchedPages == 0) return 0
        saveHistoryStep(
            pipeline = pipeline,
            recipe = recipe,
            listId = gap.listId,
            from = gap,
            step = step,
            startedAt = startedAt,
            recheckPages = null
        )
        return fetchedPages
    }

    /** Saves a history step's stories and coverage in one generation-checked transaction. */
    private suspend fun saveHistoryStep(
        pipeline: CatalogPipeline,
        recipe: Recipe,
        listId: String,
        from: ListCoverage,
        step: HistoryStep,
        startedAt: Instant,
        recheckPages: Int?
    ): ListSaveOutcome? {
        val pageNow = startedAt
        val plan = ListSavePlan(
            info = pipeline.storyInfo(),
            pages = listOf(PageItems(step.items, pageNow)),
            origin = StoryOrigin.HISTORY,
            now = pageNow,
            recipe = recipe,
            coverage = listOf(CoverageWrite.Replace(listId, step.coverage)),
            from = mapOf(listId to from),
            announceBefore = null,
            announceCutoff = null,
            recheckPages = recheckPages
        )
        val prepared = saver.prepare(plan)
        val saved = try {
            withContext(NonCancellable) {
                gate.step(pipeline.id) {
                    catalog.saveIfCurrent(pipeline.id, pipeline.generation) {
                        saver.save(plan, prepared)
                    }
                }
            }
        } catch (error: Throwable) {
            prepared.discardAll()
            throw error
        }
        if (saved == null) {
            prepared.discardAll()
            return null
        }
        prepared.commitCleanup()
        return saved
    }

    /** The coverage writes a newest answer proves, in the same form a walker would write. */
    fun buildCoverageWrites(
        answers: List<LatestAnswer>,
        startedAt: Instant,
        slack: Duration
    ): List<CoverageWrite> {
        val writes = mutableListOf<CoverageWrite>()
        for (answer in answers) {
            val listIds = answer.target.covers
            if (listIds.isEmpty()) continue
            when (val result = answer.result) {
                is ListResult.Page -> {
                    val period = result.period
                    if (period != null && result.items.isNotEmpty()) {
                        listIds.forEach { listId ->
                            writes += CoverageWrite.Period(listId, period, startedAt)
                        }
                    } else if (period == null) {
                        val page = coveragePage(result.items)
                        listIds.forEach { listId ->
                            writes += CoverageWrite.Latest(
                                listId = listId,
                                startedAt = startedAt,
                                page = page,
                                end = result.end,
                                slack = slack
                            )
                        }
                    }
                }

                ListResult.NotModified -> listIds.forEach { listId ->
                    writes += CoverageWrite.NotModified(listId, startedAt)
                }

                is ListResult.Missing -> Unit

                is ListResult.Failed -> Unit
            }
        }
        return writes
    }

    /** Records the pipeline failure and schedules the next try after its backoff. */
    suspend fun failed(
        pipeline: CatalogPipeline,
        row: PipelineEntity,
        failure: ListResult.Failed,
        intervalMinutes: Int,
        now: Instant
    ): PipelineResult {
        if (failure.kind == FailureKind.OFFLINE) {
            return PipelineResult.Skipped(failure.detail ?: failure.kind.name.lowercase())
        }
        if (failure.kind == FailureKind.RATE_LIMITED ||
            failure.kind == FailureKind.NEEDS_FOREGROUND ||
            failure.kind == FailureKind.ROBOTS
        ) {
            pipelines.scheduleNext(
                pipeline.id,
                now.toEpochMilli() + intervalMinutes * 60_000L
            )
            return PipelineResult.Skipped(failure.detail ?: failure.kind.name.lowercase())
        }
        if (failure.kind == FailureKind.TOO_LARGE && failure.detail?.startsWith("run_") == true) {
            return PipelineResult.Failed(
                failure.kind,
                failure.detail,
                failure.retryAt,
                exhausted = true
            )
        }
        val delay = backoffMillis(row.failures)
        pipelines.recordFailure(
            pipelineId = pipeline.id,
            at = now.toEpochMilli(),
            kind = failure.kind.name.lowercase(),
            pausedUntil = failure.retryAt?.toEpochMilli(),
            nextDueAt = now.toEpochMilli() + delay
        )
        catalog.recordRecipeFailure(pipeline.id, failure.kind)
        return PipelineResult.Failed(failure.kind, failure.detail, failure.retryAt)
    }

    /**
     * Records a pipeline that stopped on an unexpected exception. The failure is kept
     * apart from a recipe problem, so the recipe is not blamed for a broken disk.
     */
    suspend fun unexpected(
        pipeline: CatalogPipeline,
        row: PipelineEntity,
        detail: String?,
        now: Instant
    ): PipelineResult {
        val delay = backoffMillis(row.failures)
        withContext(NonCancellable) {
            runCatching {
                pipelines.recordFailure(
                    pipelineId = pipeline.id,
                    at = now.toEpochMilli(),
                    kind = UNEXPECTED_KIND,
                    pausedUntil = null,
                    nextDueAt = now.toEpochMilli() + delay
                )
            }
        }
        return PipelineResult.Failed(FailureKind.REFETCH, detail, retryAt = null)
    }

    /** Whether a step stopped because today's older-story allowance is used up. */
    private fun historyLimitReached(step: HistoryStep): Boolean {
        val status = step.status as? StepStatus.SetAside ?: return false
        return status.detail == HISTORY_LIMIT_DETAIL
    }

    /** Fifteen minutes doubling with each failure, never past six hours. */
    private fun backoffMillis(failures: Int): Long {
        var minutes = BACKOFF_BASE_MINUTES
        repeat(failures.coerceIn(0, 6)) {
            minutes = (minutes * 2).coerceAtMost(BACKOFF_MAX_MINUTES)
        }
        return minutes * 60_000L
    }
}
