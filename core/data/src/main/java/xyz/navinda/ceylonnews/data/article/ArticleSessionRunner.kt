package xyz.navinda.ceylonnews.data.article

import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import xyz.navinda.ceylonnews.data.catalog.CatalogPipeline
import xyz.navinda.ceylonnews.data.store.StoredArticleEntity
import xyz.navinda.ceylonnews.ingest.engine.ArticleResult
import xyz.navinda.ceylonnews.ingest.engine.FailureKind
import xyz.navinda.ceylonnews.ingest.engine.Lane
import xyz.navinda.ceylonnews.ingest.engine.RawArticle
import xyz.navinda.ceylonnews.ingest.net.RunBudget
import xyz.navinda.ceylonnews.ingest.recipe.Recipe
import xyz.navinda.ceylonnews.ingest.timeline.NetworkState

/** The opening steps for one shared article slot. */
internal class ArticleSessionRunner(private val service: ArticleService) {
    private val database = service.articleDatabase
    private val articles = database.articleDao()
    private val content = database.articleContentDao()
    private val rawCopies = service.rawCopies
    private val operations = service.operations
    private val clock = service.currentTime

    suspend fun run(slot: ArticleSlot, rowId: Long, force: Boolean) {
        try {
            runSession(slot, rowId, force)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            val row = articles.byRowId(rowId) ?: return
            val recipe = service.catalogState().pipeline(row.pipelineId)?.recipe
            publish(slot, row, recipe, extra = unknownFailure(row.url))
        }
    }

    private suspend fun runSession(slot: ArticleSlot, rowId: Long, force: Boolean) {
        val row = articles.byRowId(rowId) ?: return
        val now = Instant.ofEpochMilli(clock.nowMillis())
        val nowMillis = now.toEpochMilli()
        val state = service.catalogState()
        val pipeline = state.pipeline(row.pipelineId) ?: run {
            publish(slot, row, null, extra = missingRecipeFailure(row.url))
            return
        }
        val recipe = pipeline.recipe ?: run {
            publish(slot, row, null, extra = missingRecipeFailure(row.url))
            return
        }
        val body = content.bodyFor(row.rowId)
        val storedRaw = content.rawFor(row.rowId)?.let { rawCopies.load(it) }
        val tracked = operations.trackedFailure(row, pipeline, nowMillis)
        publish(
            slot = slot,
            row = row,
            recipe = recipe,
            extra = tracked,
            loading = body == null && !force,
            checking = body != null && force
        )
        val online = service.networkState() == NetworkState.READY
        val generation = pipeline.generation
        val canAttempt = force || operations.canAttempt(row, pipeline, nowMillis)

        val canRepairStored = storedRaw != null && canAttempt &&
            (
                body == null ||
                    (isBodyStale(body, pipeline) && !(force && online))
                )
        if (canRepairStored) {
            val raw = checkNotNull(storedRaw)
            val result = operations.processStored(recipe, raw)
            if (result is ArticleResult.Success && result.failure == null) {
                val saved = operations.handleSuccess(
                    row = row,
                    recipe = recipe,
                    pipeline = pipeline,
                    generation = generation,
                    result = result,
                    raw = raw,
                    rawFresh = false,
                    now = now,
                    track = true,
                    countCatalog = online
                )
                if (saved.stale) {
                    publish(slot, articles.byRowId(rowId) ?: row, recipe, extra = tracked)
                    return
                }
                currentCoroutineContext().ensureActive()
                val updated = articles.byRowId(rowId) ?: row
                publish(slot, updated, recipe)
                fetchEarlierEntry(slot, updated, recipe, pipeline, raw, online, false)
                return
            }
            if (!online) {
                val extra = if (result is ArticleResult.Success && result.failure != null) {
                    operations.failureForResult(result, raw, row.url)
                } else {
                    offlineFailure(row.url)
                }
                publish(slot, row, recipe, extra = extra)
                return
            }
            fetchAndApply(slot, row, recipe, pipeline, raw, now, force = true)
            return
        }

        val needsFresh = body == null || isBodyStale(body, pipeline)
        if (needsFresh) {
            if (!canAttempt) {
                publish(slot, row, recipe, extra = tracked)
                return
            }
            if (!online) {
                val extra = tracked?.takeIf { it.usingFallback } ?: offlineFailure(row.url)
                publish(slot, row, recipe, extra = extra)
                return
            }
            publish(
                slot = slot,
                row = row,
                recipe = recipe,
                extra = tracked,
                loading = body == null,
                checking = body != null
            )
            fetchAndApply(slot, row, recipe, pipeline, storedRaw, now, force)
            return
        }

        val currentBody = body
        if (hasEarlierRequest(currentBody.extractor, recipe)) {
            fetchEarlierEntry(slot, row, recipe, pipeline, storedRaw, online, force)
            return
        }
        val quietDue = isQuietUpdateDue(currentBody, row, nowMillis)
        if ((force || quietDue) && !online) {
            val extra = if (force) offlineFailure(row.url) else tracked
            publish(slot, row, recipe, extra = extra)
            return
        }
        if ((force || quietDue) && online && canAttempt) {
            publish(slot, row, recipe, extra = tracked, checking = true)
            val applied = operations.fetchAndSave(
                row = row,
                recipe = recipe,
                pipeline = pipeline,
                generation = generation,
                ref = articleRefFor(row, storedRaw),
                lane = Lane.TAP,
                budget = RunBudget.unlimited(),
                now = now
            )
            currentCoroutineContext().ensureActive()
            applyQuietResult(slot, row, recipe, applied)
            return
        }
        publish(slot, row, recipe, extra = tracked)
    }

    private suspend fun fetchAndApply(
        slot: ArticleSlot,
        row: StoredArticleEntity,
        recipe: Recipe,
        pipeline: CatalogPipeline,
        storedRaw: RawArticle?,
        now: Instant,
        force: Boolean
    ) {
        val hasBody = content.bodyFor(row.rowId) != null
        publish(
            slot = slot,
            row = row,
            recipe = recipe,
            loading = !hasBody,
            checking = hasBody
        )
        val applied = operations.fetchAndSave(
            row = row,
            recipe = recipe,
            pipeline = pipeline,
            generation = pipeline.generation,
            ref = articleRefFor(row, storedRaw),
            lane = Lane.TAP,
            budget = RunBudget.unlimited(),
            now = now
        )
        currentCoroutineContext().ensureActive()
        applyFreshResult(slot, row, recipe, applied)
    }

    private suspend fun fetchEarlierEntry(
        slot: ArticleSlot,
        row: StoredArticleEntity,
        recipe: Recipe,
        pipeline: CatalogPipeline,
        storedRaw: RawArticle?,
        online: Boolean,
        force: Boolean
    ) {
        val nowMillis = clock.nowMillis()
        val tracked = operations.trackedFailure(row, pipeline, nowMillis)
        val body = content.bodyFor(row.rowId)
        val shouldFetch = body != null &&
            hasEarlierRequest(body.extractor, recipe) &&
            online &&
            (force || operations.canAttempt(row, pipeline, nowMillis))
        if (!shouldFetch) {
            publish(slot, row, recipe, extra = tracked)
            return
        }
        publish(slot, row, recipe, extra = tracked, checking = true)
        val now = Instant.ofEpochMilli(nowMillis)
        val applied = operations.fetchAndSave(
            row = row,
            recipe = recipe,
            pipeline = pipeline,
            generation = pipeline.generation,
            ref = articleRefFor(row, storedRaw),
            lane = Lane.TAP,
            budget = RunBudget.unlimited(),
            now = now
        )
        currentCoroutineContext().ensureActive()
        applyQuietResult(slot, row, recipe, applied)
    }

    private suspend fun applyFreshResult(
        slot: ArticleSlot,
        row: StoredArticleEntity,
        recipe: Recipe,
        applied: FetchApply
    ) {
        if (applied.budgetExhausted) {
            publish(slot, row, recipe)
            return
        }
        val saved = applied.saved
        if (saved.stale) {
            publish(slot, articles.byRowId(row.rowId) ?: row, recipe)
            return
        }
        currentCoroutineContext().ensureActive()
        val updated = articles.byRowId(row.rowId) ?: row
        publish(slot, updated, recipe, extra = saved.failure)
    }

    private suspend fun applyQuietResult(
        slot: ArticleSlot,
        row: StoredArticleEntity,
        recipe: Recipe,
        applied: FetchApply
    ) {
        if (applied.budgetExhausted) {
            publish(slot, row, recipe)
            return
        }
        val saved = applied.saved
        if (saved.stale) {
            publish(slot, articles.byRowId(row.rowId) ?: row, recipe)
            return
        }
        val updated = articles.byRowId(row.rowId) ?: row
        val visibleFailure = if (applied.result is ArticleResult.Failed) {
            null
        } else if (saved.fallback && saved.status == SaveStatus.ACCEPTED) {
            saved.failure
        } else {
            null
        }
        publish(slot, updated, recipe, extra = visibleFailure)
    }

    private suspend fun publish(
        slot: ArticleSlot,
        row: StoredArticleEntity,
        recipe: Recipe?,
        extra: ArticleFailure? = null,
        loading: Boolean = false,
        checking: Boolean = false
    ) {
        if (!slot.active) return
        val state = operations.present(row, recipe, extra, loading, checking)
        slot.state.value = state
    }

    private fun offlineFailure(url: String): ArticleFailure =
        failureFor(FailureKind.OFFLINE, null, url)

    private fun unknownFailure(url: String): ArticleFailure =
        ArticleFailure(
            kind = null,
            reason = FailureReason.UNKNOWN,
            detail = null,
            publisherUrl = url
        )
}
