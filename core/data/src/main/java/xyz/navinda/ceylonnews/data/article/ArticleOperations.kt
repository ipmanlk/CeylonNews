package xyz.navinda.ceylonnews.data.article

import java.nio.charset.StandardCharsets
import java.time.Instant
import kotlinx.coroutines.CancellationException
import xyz.navinda.ceylonnews.data.catalog.CatalogPipeline
import xyz.navinda.ceylonnews.data.catalog.CatalogStore
import xyz.navinda.ceylonnews.data.catalog.isCurrent
import xyz.navinda.ceylonnews.data.catalog.markRecipeWorked
import xyz.navinda.ceylonnews.data.catalog.recordRecipeFailure
import xyz.navinda.ceylonnews.data.store.NewsDatabase
import xyz.navinda.ceylonnews.data.store.StoredArticleEntity
import xyz.navinda.ceylonnews.data.time.Clock
import xyz.navinda.ceylonnews.ingest.engine.ArticleRef
import xyz.navinda.ceylonnews.ingest.engine.ArticleResult
import xyz.navinda.ceylonnews.ingest.engine.ArticleRunner
import xyz.navinda.ceylonnews.ingest.engine.FailureKind
import xyz.navinda.ceylonnews.ingest.engine.Lane
import xyz.navinda.ceylonnews.ingest.engine.RawArticle
import xyz.navinda.ceylonnews.ingest.net.RunBudget
import xyz.navinda.ceylonnews.ingest.recipe.Recipe

internal data class SaveApply(
    val status: SaveStatus? = null,
    val failure: ArticleFailure? = null,
    val fallback: Boolean = false,
    val stale: Boolean = false
)

internal data class FetchApply(
    val raw: RawArticle,
    val result: ArticleResult,
    val saved: SaveApply,
    val budgetExhausted: Boolean = false,
    val cancelled: Boolean = false
)

/**
 * Shared article rules: retrying a wrong content type once, saving results and raw
 * copies, recording failures and rendering the state the article screen reads.
 */
internal class ArticleOperations(
    val database: NewsDatabase,
    val catalog: CatalogStore,
    val runner: ArticleRunner,
    val rawCopies: RawCopyStore,
    val persister: ArticlePersister,
    val clock: Clock,
    val wait: suspend (Long) -> Unit
) {
    val tracker = FailureTracker()
    private val articles = database.articleDao()
    private val content = database.articleContentDao()

    suspend fun present(
        row: StoredArticleEntity,
        recipe: Recipe?,
        extraFailure: ArticleFailure? = null,
        loading: Boolean = false,
        checking: Boolean = false
    ): ArticleState {
        val body = content.bodyFor(row.rowId)
        val rawEntity = content.rawFor(row.rowId)
        val rawLoaded = if (body != null && body.articleHash == null && rawEntity != null) {
            rawCopies.load(rawEntity)
        } else {
            null
        }
        val fallbackFailure = rawLoaded?.failure?.let { kind ->
            failureFor(
                kind = kind,
                detail = rawLoaded.detail,
                publisherUrl = row.url,
                retryAt = rawLoaded.retryAt,
                usingFallback = true
            )
        }
        val rawAvailable = rawEntity != null && rawCopies.exists(rawEntity.file)
        return ArticleState(
            articleId = row.articleId,
            article = summaryOf(row, recipe),
            content = decodeContent(body),
            text = body?.text,
            textLanguage = row.textLanguage,
            source = sourceOfExtractor(body?.extractor),
            failure = extraFailure ?: fallbackFailure,
            loading = loading,
            checking = checking,
            notFound = false,
            fetchedAt = body?.fetchedAt?.let(Instant::ofEpochMilli),
            checkedAt = body?.checkedAt?.let(Instant::ofEpochMilli),
            imageReferer = row.imageReferer ?: imageRefererFor(recipe, row.url),
            rawCopyAvailable = rawAvailable
        )
    }

    fun trackedFailure(
        row: StoredArticleEntity,
        pipeline: CatalogPipeline?,
        nowMillis: Long
    ): ArticleFailure? {
        val generation = pipeline?.generation ?: 0
        return tracker.snapshot(row.rowId, generation, nowMillis)?.toFailure(row.url)
    }

    fun canAttempt(row: StoredArticleEntity, pipeline: CatalogPipeline?, nowMillis: Long): Boolean =
        tracker.canAttempt(row.rowId, pipeline?.generation ?: 0, nowMillis)

    fun waitingForForeground(row: StoredArticleEntity, pipeline: CatalogPipeline?): Boolean =
        tracker.waitingForForeground(row.rowId, pipeline?.generation ?: 0)

    fun clearFailure(rowId: Long) {
        tracker.clear(rowId)
    }

    suspend fun processStored(recipe: Recipe, raw: RawArticle): ArticleResult {
        var result = safeProcess(recipe, raw)
        if (result.problemKind() == FailureKind.WRONG_TYPE) {
            wait(WRONG_TYPE_RETRY_MILLIS)
            result = safeProcess(recipe, raw)
        }
        return result
    }

    suspend fun freshAttempt(
        recipe: Recipe,
        sourceId: String,
        ref: ArticleRef,
        lane: Lane,
        budget: RunBudget
    ): Pair<RawArticle, ArticleResult> {
        var attempt = 0
        while (true) {
            val raw = try {
                runner.fetch(recipe, sourceId, ref, lane, budget)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                RawArticle(
                    url = ref.url,
                    failure = FailureKind.NETWORK,
                    detail = error.javaClass.simpleName
                )
            }
            val result = safeProcess(recipe, raw)
            if (result.problemKind() == FailureKind.WRONG_TYPE && attempt == 0) {
                wait(WRONG_TYPE_RETRY_MILLIS)
                attempt++
                continue
            }
            return raw to result
        }
    }

    suspend fun fetchAndSave(
        row: StoredArticleEntity,
        recipe: Recipe,
        pipeline: CatalogPipeline,
        generation: Long,
        ref: ArticleRef,
        lane: Lane,
        budget: RunBudget,
        now: Instant,
        track: Boolean = true,
        countCatalog: Boolean = true,
        beforeSave: (RawArticle) -> Boolean = { true }
    ): FetchApply {
        val (raw, result) = freshAttempt(recipe, pipeline.sourceId, ref, lane, budget)
        if (isRunBudgetFailure(result, raw)) {
            return FetchApply(raw, result, SaveApply(), budgetExhausted = true)
        }
        if (!beforeSave(raw)) {
            return FetchApply(raw, result, SaveApply(), cancelled = true)
        }
        val saved = when (result) {
            is ArticleResult.Success -> handleSuccess(
                row, recipe, pipeline, generation, result, raw,
                rawFresh = true, now = now, track = track, countCatalog = countCatalog
            )

            is ArticleResult.Failed -> handleFailure(
                row, recipe, pipeline, generation, result, raw,
                rawFresh = true, now = now, track = track, countCatalog = countCatalog
            )
        }
        return FetchApply(raw, result, saved)
    }

    suspend fun handleSuccess(
        row: StoredArticleEntity,
        recipe: Recipe,
        pipeline: CatalogPipeline,
        generation: Long,
        result: ArticleResult.Success,
        raw: RawArticle,
        rawFresh: Boolean,
        now: Instant,
        track: Boolean,
        countCatalog: Boolean
    ): SaveApply {
        val fallback = result.failure != null
        val status = persister.saveSuccess(
            row = row,
            recipe = recipe,
            pipeline = pipeline,
            generation = generation,
            result = result,
            raw = raw,
            rawFresh = rawFresh,
            now = now
        )
        if (status == SaveStatus.STALE) {
            return SaveApply(status = status, stale = true)
        }
        if (fallback) {
            val kind = result.failure
            val detail = raw.detail
            val retryAt = raw.retryAt ?: result.retryAt
            val current = !countCatalog || catalog.isCurrent(pipeline.id, generation)
            if (track) {
                recordFailure(
                    row,
                    pipeline,
                    kind,
                    detail,
                    retryAt,
                    now,
                    true,
                    countCatalog && current
                )
            }
            return SaveApply(
                status = status,
                failure = failureFor(
                    kind = kind,
                    detail = detail,
                    publisherUrl = row.url,
                    retryAt = retryAt,
                    usingFallback = true
                ),
                fallback = true
            )
        }
        tracker.clear(row.rowId)
        if (pipeline.fetches && catalog.isCurrent(pipeline.id, generation)) {
            catalog.markRecipeWorked(pipeline.id)
        }
        return SaveApply(status = status)
    }

    suspend fun handleFailure(
        row: StoredArticleEntity,
        recipe: Recipe?,
        pipeline: CatalogPipeline,
        generation: Long,
        result: ArticleResult.Failed,
        raw: RawArticle,
        rawFresh: Boolean,
        now: Instant,
        track: Boolean,
        countCatalog: Boolean
    ): SaveApply {
        val failure = failureForResult(result, raw, row.url)
        if (track && countCatalog && !catalog.isCurrent(pipeline.id, generation)) {
            return SaveApply(status = SaveStatus.STALE, failure = failure, stale = true)
        }
        if (rawFresh) {
            val savedRaw = persister.saveFailureRaw(
                row = row,
                pipeline = pipeline,
                generation = generation,
                raw = raw,
                failure = result.kind,
                now = now
            )
            if (savedRaw == SaveStatus.STALE) {
                return SaveApply(status = SaveStatus.STALE, failure = failure, stale = true)
            }
        }
        if (track && countCatalog && !catalog.isCurrent(pipeline.id, generation)) {
            return SaveApply(status = SaveStatus.STALE, failure = failure, stale = true)
        }
        if (track) {
            recordFailure(
                row,
                pipeline,
                result.kind,
                failure.detail,
                result.retryAt,
                now,
                false,
                countCatalog
            )
        }
        return SaveApply(status = null, failure = failure, fallback = false)
    }

    suspend fun recordFailure(
        row: StoredArticleEntity,
        pipeline: CatalogPipeline,
        kind: FailureKind?,
        detail: String?,
        retryAt: Instant?,
        now: Instant,
        usingFallback: Boolean,
        countCatalog: Boolean
    ): FailureSnapshot? {
        if (kind == null) return null
        val snapshot = tracker.record(
            rowId = row.rowId,
            generation = pipeline.generation,
            kind = kind,
            detail = detail,
            retryAt = retryAt,
            nowMillis = now.toEpochMilli(),
            usingFallback = usingFallback
        )
        if (countCatalog && kind.isRecipeProblem && pipeline.fetches) {
            catalog.recordRecipeFailure(pipeline.id, kind)
        }
        return snapshot
    }

    fun failureForResult(result: ArticleResult, raw: RawArticle?, url: String): ArticleFailure {
        val kind = result.problemKind()
        val detail = when (result) {
            is ArticleResult.Failed -> result.detail ?: raw?.detail
            is ArticleResult.Success -> raw?.detail
        }
        val retryAt = result.problemRetryAt() ?: raw?.retryAt
        val fallback = result is ArticleResult.Success && result.failure != null
        return failureFor(kind, detail, url, retryAt, fallback)
    }

    private suspend fun safeProcess(recipe: Recipe, raw: RawArticle): ArticleResult = try {
        runner.processLimited(recipe, raw)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        ArticleResult.Failed(FailureKind.WRONG_TYPE, detail = error.javaClass.simpleName)
    }

    private fun isRunBudgetFailure(result: ArticleResult, raw: RawArticle): Boolean {
        val failed = result as? ArticleResult.Failed ?: return false
        if (failed.kind != FailureKind.TOO_LARGE) return false
        val detail = failed.detail ?: raw.detail
        return detail == "run_byte_budget" || detail == "run_request_budget"
    }
}

internal fun missingRecipeFailure(url: String): ArticleFailure = ArticleFailure(
    kind = null,
    reason = FailureReason.RECIPE_MISSING,
    detail = null,
    publisherUrl = url
)

internal fun rawContentSize(raw: RawArticle?): Long {
    raw ?: return 0L
    val content = raw.content?.toByteArray(StandardCharsets.UTF_8)?.size?.toLong() ?: 0L
    val inline = raw.inlineBody?.toByteArray(StandardCharsets.UTF_8)?.size?.toLong() ?: 0L
    return content + inline
}
