package xyz.navinda.ceylonnews.ingest.engine

import java.time.Clock
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.CancellationException
import xyz.navinda.ceylonnews.ingest.engine.fetch.FetchOutcome
import xyz.navinda.ceylonnews.ingest.engine.fetch.ListFetcher
import xyz.navinda.ceylonnews.ingest.engine.time.WordTable
import xyz.navinda.ceylonnews.ingest.net.ExpectedContent
import xyz.navinda.ceylonnews.ingest.net.FetchResource
import xyz.navinda.ceylonnews.ingest.net.HttpFetcher
import xyz.navinda.ceylonnews.ingest.net.RunBudget
import xyz.navinda.ceylonnews.ingest.recipe.ArticleAs
import xyz.navinda.ceylonnews.ingest.recipe.ArticleSource
import xyz.navinda.ceylonnews.ingest.recipe.Fetch
import xyz.navinda.ceylonnews.ingest.recipe.Recipe
import xyz.navinda.ceylonnews.ingest.recipe.Value

/**
 * Runs an article recipe: `fetch` walks the `from` chain and keeps the reduced copy of
 * the winning entry; `process` is pure and repeats the same evaluation on stored data.
 */
class RecipeArticleRunner(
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
    private val network = ListFetcher(fetcher, renderer, clock)

    override suspend fun fetch(
        recipe: Recipe,
        sourceId: String,
        ref: ArticleRef,
        lane: Lane,
        budget: RunBudget
    ): RawArticle {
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
                usesRef(entry.fetch) &&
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
                    network.fetch(
                        fetch = fetch,
                        values = placeholderValues(recipe, ref),
                        sourceId = sourceId,
                        site = recipe.site,
                        browser = recipe.browser,
                        lane = lane,
                        budget = budget,
                        validators = null,
                        expected = expected,
                        resource = FetchResource.PAGE,
                        tick = { deadline.tick() },
                        tokenWork = { block ->
                            limiter.withPermit {
                                deadline.resume()
                                try {
                                    block()
                                } finally {
                                    deadline.pause()
                                }
                            }
                        }
                    )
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
                    FetchOutcome.Failed(FailureKind.NETWORK, detail = error.javaClass.simpleName)
                }
                when (outcome) {
                    is FetchOutcome.Failed -> {
                        tried += "$wire:${outcome.kind.name.lowercase()}"
                        attempts += Attempt(outcome.kind, outcome.retryAt, outcome.detail)
                        continue
                    }

                    FetchOutcome.NotModified -> {
                        tried += "$wire:wrong_type"
                        attempts += Attempt(FailureKind.WRONG_TYPE, detail = "not_modified")
                        continue
                    }

                    is FetchOutcome.Success -> {
                        val answer = outcome.answer
                        rawForEntry = base.copy(
                            finalUrl = answer.finalUrl,
                            status = answer.status,
                            contentType = answer.headers?.get("Content-Type"),
                            fetchedAt = answer.fetchedAt,
                            answerNow = answer.answerNow
                        )
                        content = answer.text
                    }
                }
            }

            val evaluation = try {
                limiter.withPermit {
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
                is EntryEvaluation.Passed -> {
                    val first = attempts.firstOrNull()
                    return rawForEntry.copy(
                        content = evaluation.reducedContent,
                        kind = entry.kind,
                        entryIndex = index,
                        failure = first?.kind,
                        retryAt = first?.retryAt,
                        detail = first?.detail,
                        tried = tried.toList()
                    )
                }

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
        if (raw.kind == null && raw.failure != null) {
            return ArticleResult.Failed(raw.failure, raw.retryAt, raw.detail, raw.tried)
        }
        val entries = entriesFor(recipe, raw)
        if (raw.kind != null && entries.isEmpty()) {
            return ArticleResult.Failed(
                FailureKind.REFETCH,
                detail = "recipe_changed",
                tried = raw.tried
            )
        }
        val lazyAttributes = recipe.article.image.lazyAttributes
        val finds = embeddedFinds(recipe)
        val deadline = ArticleDeadline(limitNanos, nanoTime)
        val tried = raw.tried.toMutableList()
        val attempts = mutableListOf<Attempt>()
        var result: ArticleResult.Success? = null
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
                    return ArticleResult.Failed(
                        FailureKind.TIMEOUT,
                        detail = "processing_timeout",
                        tried = tried.toList()
                    )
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
                        val first = attempts.firstOrNull()
                        result = evaluation.result.copy(
                            failure = raw.failure ?: first?.kind,
                            retryAt = if (raw.failure != null) raw.retryAt else first?.retryAt,
                            tried = tried.toList()
                        )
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
        result?.let { return it }
        val failure = chooseFailure(attempts)
        return ArticleResult.Failed(failure.kind, failure.retryAt, failure.detail, tried.toList())
    }

    override suspend fun processLimited(recipe: Recipe, raw: RawArticle): ArticleResult =
        limiter.withPermit { process(recipe, raw) }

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
        meaningful?.kind?.let { kind ->
            return FailureChoice(kind, meaningful.retryAt, meaningful.detail)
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

    private fun placeholderValues(recipe: Recipe, ref: ArticleRef): Map<String, String> {
        val site = recipe.site.domains.firstOrNull()?.trim()?.trim('.')?.trimEnd('/')
            ?.takeIf { it.isNotEmpty() }
        return buildMap {
            put("url", ref.url)
            put("ref", ref.ref.orEmpty())
            if (site != null) put("site", "https://$site")
        }
    }

    private fun usesRef(fetch: Fetch): Boolean = fetch.toString().contains("{ref}")

    private fun entriesFor(
        recipe: Recipe,
        raw: RawArticle
    ): List<Pair<Int, ArticleSource>> {
        val all = recipe.article.from
        val kind = raw.kind ?: return all.mapIndexed { index, entry -> index to entry }
        val matching = all.mapIndexedNotNull { index, entry ->
            if (entry.kind == kind) index to entry else null
        }
        if (matching.isEmpty()) return emptyList()
        val ordered = mutableListOf<Pair<Int, ArticleSource>>()
        val preferred = raw.entryIndex?.let { index -> matching.firstOrNull { it.first == index } }
        if (preferred != null) ordered += preferred
        matching.forEach { candidate ->
            if (candidate != preferred) ordered += candidate
        }
        all.forEachIndexed { index, entry ->
            if ((entry.kind == ArticleAs.INLINE || entry.kind == ArticleAs.EXCERPT) &&
                ordered.none { it.first == index }
            ) {
                ordered += index to entry
            }
        }
        return ordered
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
