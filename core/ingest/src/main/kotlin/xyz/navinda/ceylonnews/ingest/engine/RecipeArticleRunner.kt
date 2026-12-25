package xyz.navinda.ceylonnews.ingest.engine

import java.time.Clock
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.CancellationException
import xyz.navinda.ceylonnews.ingest.engine.time.WordTable
import xyz.navinda.ceylonnews.ingest.net.ExpectedContent
import xyz.navinda.ceylonnews.ingest.net.HttpFetcher
import xyz.navinda.ceylonnews.ingest.recipe.ArticleAs
import xyz.navinda.ceylonnews.ingest.recipe.ArticleSource
import xyz.navinda.ceylonnews.ingest.recipe.Recipe
import xyz.navinda.ceylonnews.ingest.recipe.Value

/**
 * Runs an article recipe: `fetch` walks the `from` chain and keeps the reduced copy of
 * the winning entry; `process` is pure and repeats the same evaluation on stored data.
 */
class RecipeArticleRunner(
    private val sourceId: String = "",
    private val fetcher: HttpFetcher? = null,
    private val tables: Map<String, WordTable> = emptyMap(),
    private val english: WordTable,
    private val renderer: PageRenderer? = null,
    private val clock: Clock = Clock.systemUTC(),
    private val limiter: ArticleWorkLimiter = ArticleWorkLimiter.shared,
    processingLimit: Duration = Duration.ofSeconds(2),
    private val nanoTime: () -> Long = System::nanoTime
) : ArticleRunner {
    private val limitNanos = processingLimit.toNanos().coerceAtLeast(0)
    private val languages = ArticleLanguageCache(english, tables)
    private val request = ArticleRequest(sourceId, fetcher, renderer, clock, limiter)

    override suspend fun fetch(recipe: Recipe, ref: ArticleRef, lane: Lane): RawArticle {
        val plan = languages.get(recipe.words)
            ?: return RawArticle(
                url = ref.url,
                failure = FailureKind.WRONG_TYPE,
                detail = "missing_words"
            )
        val base = RawArticle(
            url = ref.url,
            ref = ref.ref,
            title = ref.title,
            time = ref.time,
            image = ref.image,
            inlineBody = ref.inlineBody,
            excerpt = ref.excerpt
        )
        val tried = mutableListOf<String>()
        val attempts = mutableListOf<Attempt>()
        val lazyAttributes = recipe.article.image.lazyAttributes
        val finds = embeddedFinds(recipe)
        val deadline = ArticleDeadline(limitNanos, nanoTime)

        for ((index, entry) in recipe.article.from.withIndex()) {
            val wire = entry.kind.wire()
            if (entry.kind == ArticleAs.JSON &&
                entry.fetch != null &&
                request.usesRef(entry.fetch) &&
                ref.ref.isNullOrBlank()
            ) {
                tried += "$wire:no_ref"
                continue
            }
            var rawForEntry = base
            var content: String? = null
            if (entry.kind == ArticleAs.PAGE || entry.kind == ArticleAs.JSON) {
                val fetch = entry.fetch
                if (fetch == null) {
                    tried += "$wire:missing_fetch"
                    attempts += Attempt(FailureKind.WRONG_TYPE, detail = "missing_fetch")
                    continue
                }
                val expected = if (entry.kind == ArticleAs.JSON && entry.embedded == null) {
                    ExpectedContent.JSON
                } else {
                    ExpectedContent.HTML
                }
                val outcome = try {
                    request.fetchEntry(recipe, base, fetch, expected, lane, deadline)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (timeout: ArticleTimeout) {
                    tried += "$wire:processing_timeout"
                    return failedRaw(
                        base,
                        FailureKind.TIMEOUT,
                        tried,
                        detail = "processing_timeout"
                    )
                } catch (error: Exception) {
                    EntryFetchOutcome.Failure(
                        FailureKind.NETWORK,
                        detail = error.javaClass.simpleName
                    )
                }
                when (outcome) {
                    is EntryFetchOutcome.Failure -> {
                        tried += "$wire:${outcome.kind.name.lowercase()}"
                        attempts += Attempt(outcome.kind, outcome.retryAt, outcome.detail)
                        continue
                    }

                    is EntryFetchOutcome.Data -> {
                        rawForEntry = base.copy(
                            finalUrl = outcome.finalUrl,
                            status = outcome.status,
                            contentType = outcome.contentType,
                            fetchedAt = outcome.fetchedAt
                        )
                        content = outcome.text
                    }
                }
            }

            val evaluation = try {
                limiter.withPermitSuspend {
                    deadline.resume()
                    try {
                        ArticleEntryEvaluator.evaluate(
                            recipe = recipe,
                            raw = rawForEntry,
                            entry = entry,
                            rawContent = content,
                            plan = plan,
                            lazyAttributes = lazyAttributes,
                            embeddedFinds = finds,
                            clock = clock,
                            tick = { deadline.tick() }
                        )
                    } finally {
                        deadline.pause()
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (timeout: ArticleTimeout) {
                tried += "$wire:processing_timeout"
                return failedRaw(base, FailureKind.TIMEOUT, tried, detail = "processing_timeout")
            } catch (error: Exception) {
                EntryEvaluation.Failed(
                    "processing_error",
                    FailureKind.WRONG_TYPE,
                    error.javaClass.simpleName
                )
            }
            when (evaluation) {
                is EntryEvaluation.Passed -> return rawForEntry.copy(
                    content = evaluation.reducedContent,
                    kind = entry.kind,
                    entryIndex = index,
                    tried = tried.toList()
                )

                is EntryEvaluation.Failed -> {
                    tried += "$wire:${evaluation.reason}"
                    attempts += Attempt(
                        evaluation.kind,
                        detail = evaluation.detail ?: evaluation.reason,
                        checksFailed = evaluation.checksFailed
                    )
                }
            }
        }
        val failure = chooseFailure(attempts)
        return failedRaw(base, failure.kind, tried, failure.retryAt, failure.detail)
    }

    override fun process(recipe: Recipe, raw: RawArticle): ArticleResult {
        val plan = languages.get(recipe.words)
            ?: return ArticleResult.Failed(
                FailureKind.WRONG_TYPE,
                detail = "missing_words",
                tried = raw.tried
            )
        val failedKind = raw.failure
        if (raw.content == null && failedKind != null) {
            return ArticleResult.Failed(failedKind, raw.retryAt, raw.detail, raw.tried)
        }
        val lazyAttributes = recipe.article.image.lazyAttributes
        val finds = embeddedFinds(recipe)
        val deadline = ArticleDeadline(limitNanos, nanoTime)
        val tried = raw.tried.toMutableList()
        val attempts = mutableListOf<Attempt>()
        var result: ArticleResult? = null
        val entries = entriesFor(recipe, raw)

        try {
            limiter.withPermit {
                deadline.resume()
                try {
                    entries@ for ((_, entry) in entries) {
                        val content = when (entry.kind) {
                            ArticleAs.PAGE, ArticleAs.JSON -> raw.content
                            ArticleAs.INLINE, ArticleAs.EXCERPT -> null
                        }
                        val evaluation = try {
                            ArticleEntryEvaluator.evaluate(
                                recipe = recipe,
                                raw = raw,
                                entry = entry,
                                rawContent = content,
                                plan = plan,
                                lazyAttributes = lazyAttributes,
                                embeddedFinds = finds,
                                clock = clock,
                                tick = { deadline.tick() }
                            )
                        } catch (timeout: ArticleTimeout) {
                            tried += "${entry.kind.wire()}:processing_timeout"
                            result = ArticleResult.Failed(
                                FailureKind.TIMEOUT,
                                detail = "processing_timeout",
                                tried = tried.toList()
                            )
                            break@entries
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            EntryEvaluation.Failed(
                                "processing_error",
                                FailureKind.WRONG_TYPE,
                                error.javaClass.simpleName
                            )
                        }
                        when (evaluation) {
                            is EntryEvaluation.Passed -> {
                                result = evaluation.result
                                break@entries
                            }

                            is EntryEvaluation.Failed -> {
                                tried += "${entry.kind.wire()}:${evaluation.reason}"
                                attempts += Attempt(
                                    evaluation.kind,
                                    detail = evaluation.detail ?: evaluation.reason,
                                    checksFailed = evaluation.checksFailed
                                )
                            }
                        }
                    }
                } finally {
                    deadline.pause()
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        }
        val chosen = result
        if (chosen != null) return chosen
        val failure = chooseFailure(attempts)
        return ArticleResult.Failed(failure.kind, failure.retryAt, failure.detail, tried.toList())
    }

    private data class Attempt(
        val kind: FailureKind?,
        val retryAt: Instant? = null,
        val detail: String? = null,
        val checksFailed: Boolean = false
    )

    private data class FailureChoice(
        val kind: FailureKind,
        val retryAt: Instant? = null,
        val detail: String? = null
    )

    private fun chooseFailure(attempts: List<Attempt>): FailureChoice {
        val timeout = attempts.firstOrNull { it.kind == FailureKind.TIMEOUT }
        if (timeout != null) {
            return FailureChoice(FailureKind.TIMEOUT, timeout.retryAt, timeout.detail)
        }
        if (attempts.any { it.checksFailed || it.kind == FailureKind.CHECKS_FAILED }) {
            return FailureChoice(FailureKind.CHECKS_FAILED, detail = "checks_failed")
        }
        val meaningful = attempts.firstOrNull { attempt ->
            val kind = attempt.kind
            kind != null && kind != FailureKind.NO_BODY && kind != FailureKind.CHECKS_FAILED
        }
        val meaningfulKind = meaningful?.kind
        if (meaningful != null && meaningfulKind != null) {
            return FailureChoice(meaningfulKind, meaningful.retryAt, meaningful.detail)
        }
        val body = attempts.firstOrNull { it.kind == FailureKind.NO_BODY }
        return FailureChoice(
            FailureKind.NO_BODY,
            body?.retryAt,
            body?.detail ?: "no_body"
        )
    }

    private fun failedRaw(
        base: RawArticle,
        kind: FailureKind,
        tried: List<String>,
        retryAt: Instant? = null,
        detail: String? = null
    ): RawArticle = base.copy(
        failure = kind,
        retryAt = retryAt,
        detail = detail,
        tried = tried.toList()
    )

    private fun entriesFor(
        recipe: Recipe,
        raw: RawArticle
    ): List<Pair<Int, ArticleSource>> {
        val all = recipe.article.from
        if (raw.kind != null) {
            val index = raw.entryIndex ?: all.indexOfFirst { it.kind == raw.kind }
            val entry = all.getOrNull(index)
            return if (entry != null) listOf(index to entry) else emptyList()
        }
        return all.mapIndexed { index, entry -> index to entry }
    }

    private fun embeddedFinds(recipe: Recipe): List<Value> =
        recipe.article.from.mapNotNull { entry -> entry.embedded?.find }.distinct()

    private fun ArticleAs.wire(): String = when (this) {
        ArticleAs.PAGE -> "page"
        ArticleAs.JSON -> "json"
        ArticleAs.INLINE -> "inline"
        ArticleAs.EXCERPT -> "excerpt"
    }
}
