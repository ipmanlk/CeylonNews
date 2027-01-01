package xyz.navinda.ceylonnews.data.feed

import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import xyz.navinda.ceylonnews.data.article.RawCopyStore
import xyz.navinda.ceylonnews.data.catalog.CatalogPipeline
import xyz.navinda.ceylonnews.data.catalog.CatalogStore
import xyz.navinda.ceylonnews.data.catalog.markRecipeWorked
import xyz.navinda.ceylonnews.data.catalog.recheckPages
import xyz.navinda.ceylonnews.data.catalog.saveIfCurrent
import xyz.navinda.ceylonnews.data.fetch.refreshBudget
import xyz.navinda.ceylonnews.data.settings.RecommendedSources
import xyz.navinda.ceylonnews.data.settings.UserSettings
import xyz.navinda.ceylonnews.data.store.CoverageStore
import xyz.navinda.ceylonnews.data.store.NewsDatabase
import xyz.navinda.ceylonnews.data.store.PipelineEntity
import xyz.navinda.ceylonnews.data.time.Clock
import xyz.navinda.ceylonnews.ingest.engine.ArticleRunner
import xyz.navinda.ceylonnews.ingest.engine.FailureKind
import xyz.navinda.ceylonnews.ingest.engine.Lane
import xyz.navinda.ceylonnews.ingest.engine.ListResult
import xyz.navinda.ceylonnews.ingest.engine.ListRunner
import xyz.navinda.ceylonnews.ingest.engine.time.StoryOrigin
import xyz.navinda.ceylonnews.ingest.net.RunBudget
import xyz.navinda.ceylonnews.ingest.recipe.History
import xyz.navinda.ceylonnews.ingest.recipe.Recipe
import xyz.navinda.ceylonnews.ingest.timeline.DATE_MISSING_DETAIL
import xyz.navinda.ceylonnews.ingest.timeline.NetworkState
import xyz.navinda.ceylonnews.ingest.timeline.PipelineGate

/** How far back a stored story can still be announced as new. */
private const val ALERT_WINDOW_HOURS = 24L

/**
 * Fetches the newest stories of the pipelines that are due and saves them with the
 * coverage their answers prove.
 *
 * Every pipeline's answers are held in memory until all its newest lists answered.
 * Stories, keys, search rows, inline text, coverage, validators, health and the next
 * due time then commit in one generation-checked transaction, so a failure or a recipe
 * change neither leaves half a page behind nor saves an old one.
 */
class RefreshService(
    private val lists: ListRunner,
    private val articles: ArticleRunner,
    private val database: NewsDatabase,
    private val catalog: CatalogStore,
    private val clock: Clock,
    private val settings: suspend () -> UserSettings,
    private val network: suspend () -> NetworkState = { NetworkState.READY },
    private val limits: RefreshLimits = RefreshLimits(),
    private val gate: PipelineGate = PipelineGate.shared,
    private val rawCopies: RawCopyStore? = null
) {
    private val publisher = RefreshProgressPublisher()
    private val inFlight = PipelinesInFlight()
    private val saver = ListSaver(database, clock::nowMillis, rawCopies)
    private val preparer = InlineBodyPreparer(database, articles)
    private val followUps = RefreshFollowUps(
        lists = lists,
        database = database,
        catalog = catalog,
        clock = clock,
        gate = gate,
        publisher = publisher,
        saver = saver
    )
    private val coverage = CoverageStore(database)
    private val pipelines = database.pipelineDao()
    private val articlesDao = database.articleDao()

    /** What the screen can show while a refresh runs. */
    val progress: StateFlow<RefreshProgress> get() = publisher.flow

    /** Runs one refresh pass and reports what it wrote. */
    suspend fun refresh(request: RefreshRequest = RefreshRequest()): RefreshReport {
        val state = catalog.state.value ?: catalog.load()
        val user = settings()
        val now = Instant.ofEpochMilli(clock.nowMillis())
        val eligible = eligiblePipelines(state.pipelines, user, state.recommended, request)
        val networkNow = if (request.network == NetworkState.READY) network() else request.network
        if (networkNow != NetworkState.READY) {
            return RefreshReport(
                pipelines = eligible.size,
                visited = eligible.size,
                skipped = eligible.size
            )
        }
        val budget = refreshBudget(limits.bytes(request.foreground))
        val deadline = if (request.foreground) {
            Long.MAX_VALUE
        } else {
            System.nanoTime() + limits.backgroundMinutes * 60 * 1_000_000_000L
        }
        publisher.begin(RefreshProgress(RefreshPhase.STARTING, 0, eligible.size))
        val pass = RefreshPass(publisher, inFlight, now, deadline, eligible.size, request)
        val results = pass.run(eligible, pipelines::byId) { pipeline, row, done ->
            try {
                refreshPipeline(
                    pipeline = pipeline,
                    row = row,
                    policy = state.policy,
                    user = user,
                    request = request,
                    budget = budget,
                    now = now,
                    done = done,
                    total = eligible.size
                )
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                followUps.unexpected(pipeline, row, error.message, now)
            }
        }

        var skipped = 0
        var stale = 0
        var stories = 0
        var rejected = 0
        var announced = 0
        var bodies = 0
        var notModified = 0
        var gapRequests = 0
        var recheckedPages = 0
        val failureIds = mutableListOf<String>()
        for ((pipeline, outcome) in results) {
            when (outcome) {
                is PipelineResult.Saved -> {
                    stories += outcome.stats.stories
                    rejected += outcome.stats.rejected
                    announced += outcome.stats.announced
                    bodies += outcome.stats.bodies
                    notModified += outcome.notModified
                    gapRequests += outcome.gapRequests
                    recheckedPages += outcome.recheckedPages
                }

                PipelineResult.Stale -> stale++

                is PipelineResult.Skipped -> skipped++

                is PipelineResult.Failed -> failureIds += pipeline.id
            }
        }
        publisher.publish(RefreshProgress(RefreshPhase.DONE, eligible.size, eligible.size))
        return RefreshReport(
            pipelines = eligible.size,
            visited = eligible.size,
            skipped = skipped,
            stale = stale,
            stories = stories,
            rejected = rejected,
            announced = announced,
            bodies = bodies,
            notModified = notModified,
            gapRequests = gapRequests,
            recheckedPages = recheckedPages,
            failures = failureIds
        )
    }

    private fun eligiblePipelines(
        pipelines: List<CatalogPipeline>,
        user: UserSettings,
        recommended: RecommendedSources,
        request: RefreshRequest
    ): List<CatalogPipeline> {
        val language = request.language
        val sourceIds = request.sourceIds
        return pipelines.filter { pipeline ->
            pipeline.fetches &&
                (language == null || pipeline.language == language) &&
                if (sourceIds != null) {
                    pipeline.sourceId in sourceIds
                } else {
                    user.sourcesFor(pipeline.language, recommended)
                        ?.let { pipeline.sourceId in it } ?: true
                }
        }
    }

    private suspend fun refreshPipeline(
        pipeline: CatalogPipeline,
        row: PipelineEntity,
        policy: xyz.navinda.ceylonnews.ingest.recipe.BundlePolicy,
        user: UserSettings,
        request: RefreshRequest,
        budget: RunBudget,
        now: Instant,
        done: Int,
        total: Int
    ): PipelineResult {
        val recipe = pipeline.recipe ?: return PipelineResult.Skipped("recipe_missing")
        val intervalMinutes = refreshIntervalMinutes(
            user.refreshIntervalMinutes,
            recipe,
            policy
        )
        val targets = latestTargets(recipe)
        if (targets.isEmpty()) return PipelineResult.Skipped("no_latest_list")
        val history = recipe.history as? History.Pages
        val slack = Duration.ofMinutes(
            (history?.orderSlackMinutes ?: 0).toLong().coerceAtLeast(0)
        )
        val startedAt = Instant.ofEpochMilli(clock.nowMillis())
        val singleTarget = targets.size == 1
        val validators = if (singleTarget) storedValidators(row) else null
        val from = targets
            .flatMap { target -> target.covers }
            .distinct()
            .associateWith { listId -> coverage.loadList(pipeline.id, listId) }

        publisher.publish(
            RefreshProgress(
                phase = RefreshPhase.FETCHING,
                done = done,
                total = total,
                pipelineId = pipeline.id,
                sourceName = pipeline.sourceName
            )
        )
        val answers = mutableListOf<LatestAnswer>()
        var notModified = 0
        for (target in targets) {
            currentCoroutineContext().ensureActive()
            var sent = validators
            var refetched = false
            while (true) {
                val result = lists.latest(
                    recipe = recipe,
                    sourceId = pipeline.sourceId,
                    validators = sent,
                    lane = Lane.REFRESH,
                    listId = target.listId,
                    budget = budget,
                    pipelineId = pipeline.id
                )
                if (result is ListResult.Page && result.period != null &&
                    result.items.isEmpty()
                ) {
                    answers += LatestAnswer(target, ListResult.Missing())
                    break
                }
                if (result is ListResult.NotModified) {
                    notModified++
                    val missingRange = target.covers.any { from[it]?.top == null }
                    if (missingRange && !refetched) {
                        if (singleTarget) pipelines.clearValidators(pipeline.id)
                        sent = null
                        refetched = true
                        notModified--
                        continue
                    }
                }
                answers += LatestAnswer(target, result)
                break
            }
            val failed = answers.last().result as? ListResult.Failed
            if (failed != null) {
                return followUps.failed(pipeline, row, failed, intervalMinutes, now)
            }
        }
        if (answers.all { it.result is ListResult.Missing }) {
            pipelines.clearValidators(pipeline.id)
            return followUps.failed(
                pipeline = pipeline,
                row = row,
                failure = ListResult.Failed(FailureKind.NO_ITEMS, detail = DATE_MISSING_DETAIL),
                intervalMinutes = intervalMinutes,
                now = now
            )
        }

        val announceBefore = row.firstOkAt?.let {
            articlesDao.sortAtAtOffset(pipeline.id, 0) ?: Long.MIN_VALUE
        }
        val announceCutoff = startedAt.minus(Duration.ofHours(ALERT_WINDOW_HOURS))
        val coverageWrites = followUps.buildCoverageWrites(answers, startedAt, slack)
        val pages = answers.mapNotNull { answer ->
            (answer.result as? ListResult.Page)?.let { page ->
                PageItems(page.items, page.answerNow)
            }
        }
        val info = pipeline.storyInfo()
        val observedPageSize = pages.maxOfOrNull { it.items.size }
        val prepared = preparer.prepare(
            info = info,
            recipe = recipe,
            items = pages.flatMap { it.items },
            now = now
        )

        val plan = ListSavePlan(
            info = info,
            pages = pages,
            origin = StoryOrigin.LATEST,
            now = now,
            recipe = recipe,
            coverage = coverageWrites,
            from = from,
            announceBefore = announceBefore,
            announceCutoff = announceCutoff,
            recheckPages = null,
            preparedBodies = prepared
        )
        publisher.publish(
            RefreshProgress(
                phase = RefreshPhase.SAVING,
                done = done,
                total = total,
                pipelineId = pipeline.id,
                sourceName = pipeline.sourceName
            )
        )
        val preparedSave = saver.prepare(plan)
        val saved = try {
            withContext(NonCancellable) {
                gate.step(pipeline.id) {
                    catalog.saveIfCurrent(pipeline.id, pipeline.generation) {
                        val outcome = saver.save(plan, preparedSave)
                        if (singleTarget) {
                            val answer = answers.singleOrNull()?.result
                            if (answer is ListResult.Page && answer.period?.previous != true) {
                                pipelines.saveValidators(
                                    pipeline.id,
                                    answer.validators?.etag,
                                    answer.validators?.lastModified
                                )
                            } else if (answer !is ListResult.NotModified) {
                                pipelines.clearValidators(pipeline.id)
                            }
                        } else {
                            pipelines.clearValidators(pipeline.id)
                        }
                        if (outcome.forgetValidators.isNotEmpty()) {
                            pipelines.clearValidators(pipeline.id)
                        }
                        pipelines.recordSuccess(pipeline.id, clock.nowMillis())
                        pipelines.scheduleNext(
                            pipeline.id,
                            clock.nowMillis() + intervalMinutes * 60_000L
                        )
                        outcome
                    }
                }
            }
        } catch (error: Throwable) {
            preparedSave.discardAll()
            throw error
        }
        if (saved == null) {
            preparedSave.discardAll()
            return PipelineResult.Stale
        }
        preparedSave.commitCleanup()
        catalog.markRecipeWorked(pipeline.id)

        var gapRequests = 0
        var recheckedPages = 0
        val recheckRemaining = catalog.recheckPages(pipeline.id)
        if (recheckRemaining > 0 && history != null) {
            val result = followUps.recheck(
                pipeline = pipeline,
                recipe = recipe,
                history = history,
                remaining = recheckRemaining,
                budget = budget,
                historyPerDay = policy.historyPerDay,
                observedPageSize = observedPageSize
            )
            recheckedPages = result.first
            gapRequests = 0
            if (result.second) return PipelineResult.Stale
        } else if (user.preloadArticles) {
            gapRequests = followUps.fillGap(
                pipeline = pipeline,
                recipe = recipe,
                budget = budget,
                now = now,
                historyPerDay = policy.historyPerDay,
                observedPageSize = observedPageSize
            )
        }
        return PipelineResult.Saved(
            stats = saved.stats,
            notModified = notModified,
            gapRequests = gapRequests,
            recheckedPages = recheckedPages
        )
    }
}
