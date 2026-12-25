package xyz.navinda.ceylonnews.ingest.engine

import java.time.Clock
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import kotlinx.serialization.json.Json
import xyz.navinda.ceylonnews.ingest.engine.extract.ExtractionSource
import xyz.navinda.ceylonnews.ingest.engine.extract.ExtractorReader
import xyz.navinda.ceylonnews.ingest.net.ExpectedContent
import xyz.navinda.ceylonnews.ingest.net.FetchResource
import xyz.navinda.ceylonnews.ingest.net.FetchResult
import xyz.navinda.ceylonnews.ingest.net.HttpFetcher
import xyz.navinda.ceylonnews.ingest.net.RunBudget
import xyz.navinda.ceylonnews.ingest.net.buildUrl
import xyz.navinda.ceylonnews.ingest.recipe.Fetch
import xyz.navinda.ceylonnews.ingest.recipe.HttpMethod
import xyz.navinda.ceylonnews.ingest.recipe.Recipe
import xyz.navinda.ceylonnews.ingest.recipe.Value
import xyz.navinda.ceylonnews.ingest.recipe.Via
import xyz.navinda.ceylonnews.ingest.recipe.mergeOverride

/** The answer of one article request after placeholders and prepare are handled. */
internal sealed interface EntryFetchOutcome {
    data class Data(
        val text: String,
        val finalUrl: String,
        val status: Int,
        val contentType: String?,
        val fetchedAt: Instant
    ) : EntryFetchOutcome

    data class Failure(
        val kind: FailureKind,
        val retryAt: Instant? = null,
        val detail: String? = null
    ) : EntryFetchOutcome
}

/** Expands request placeholders, runs `prepare` and chooses HTTP or the browser. */
internal class ArticleRequest(
    private val sourceId: String,
    private val fetcher: HttpFetcher?,
    private val renderer: PageRenderer?,
    private val clock: Clock,
    private val limiter: ArticleWorkLimiter
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val cache = PrepareCache({ clock.millis() })

    fun usesRef(fetch: Fetch): Boolean = fetch.toString().contains("{ref}")

    suspend fun fetchEntry(
        recipe: Recipe,
        raw: RawArticle,
        fetch: Fetch,
        expected: ExpectedContent,
        lane: Lane,
        deadline: ArticleDeadline
    ): EntryFetchOutcome {
        val base = PlaceholderContext(url = raw.url, ref = raw.ref, tokens = emptyMap())
        val tokens = mutableMapOf<String, String>()
        val prepare = fetch.prepare
        if (prepare != null) {
            if (prepare.fetch.prepare != null) {
                return EntryFetchOutcome.Failure(
                    FailureKind.WRONG_TYPE,
                    detail = "nested_prepare"
                )
            }
            val expanded = when (
                val result = ArticlePlaceholders.expand(
                    recipe.site,
                    prepare.fetch,
                    base
                )
            ) {
                is ExpandedFetch.Failed -> return EntryFetchOutcome.Failure(
                    FailureKind.WRONG_TYPE,
                    detail = result.detail
                )

                is ExpandedFetch.Ok -> result.fetch
            }
            val cached = cache.get(sourceId, expanded, prepare.take)
            if (cached != null) {
                tokens.putAll(cached)
            } else {
                val outcome = perform(recipe, expanded, lane, ExpectedContent.ANY)
                if (outcome is EntryFetchOutcome.Failure) return outcome
                val data = (outcome as EntryFetchOutcome.Data)
                val extracted = limiter.withPermitSuspend {
                    deadline.resume()
                    try {
                        extractTokens(prepare.take, data, deadline)
                    } finally {
                        deadline.pause()
                    }
                }
                when (extracted) {
                    is TokenResult.Failed -> return EntryFetchOutcome.Failure(
                        FailureKind.WRONG_TYPE,
                        detail = extracted.detail
                    )

                    is TokenResult.Ok -> {
                        cache.put(sourceId, expanded, prepare.take, extracted.values)
                        tokens.putAll(extracted.values)
                    }
                }
            }
        }
        val context = base.copy(tokens = tokens)
        val main = when (val result = ArticlePlaceholders.expand(recipe.site, fetch, context)) {
            is ExpandedFetch.Failed -> return EntryFetchOutcome.Failure(
                FailureKind.WRONG_TYPE,
                detail = result.detail
            )

            is ExpandedFetch.Ok -> result.fetch
        }
        return perform(recipe, main, lane, expected)
    }

    private suspend fun perform(
        recipe: Recipe,
        fetch: Fetch,
        lane: Lane,
        expected: ExpectedContent
    ): EntryFetchOutcome {
        val via = fetch.via.ifEmpty { listOf(Via.HTTP) }
        var last: EntryFetchOutcome.Failure? = null
        for ((index, way) in via.withIndex()) {
            when (way) {
                Via.HTTP -> {
                    val http = fetcher
                        ?: return EntryFetchOutcome.Failure(
                            FailureKind.NETWORK,
                            detail = "no_fetcher"
                        )
                    val result = http.fetch(
                        sourceId,
                        recipe.site,
                        fetch,
                        lane,
                        RunBudget.unlimited(),
                        expected,
                        FetchResource.PAGE
                    )
                    when (result) {
                        is FetchResult.Success -> return EntryFetchOutcome.Data(
                            text = result.bodyText(recipe.site.charset),
                            finalUrl = result.url,
                            status = result.status,
                            contentType = result.contentType,
                            fetchedAt = result.fetchedAt
                        )

                        FetchResult.NotModified -> return EntryFetchOutcome.Failure(
                            FailureKind.WRONG_TYPE,
                            detail = "not_modified"
                        )

                        is FetchResult.Failed -> {
                            last = EntryFetchOutcome.Failure(
                                result.kind,
                                result.retryAt,
                                result.detail
                            )
                            if (result.kind == FailureKind.BOT_CHECK &&
                                via.drop(index + 1).contains(Via.BROWSER)
                            ) {
                                continue
                            }
                            return last
                        }
                    }
                }

                Via.BROWSER -> {
                    if (fetch.method != HttpMethod.GET) {
                        return EntryFetchOutcome.Failure(
                            FailureKind.WRONG_TYPE,
                            detail = "browser_post"
                        )
                    }
                    if (renderer == null || lane == Lane.BACKGROUND) {
                        return EntryFetchOutcome.Failure(
                            FailureKind.NEEDS_FOREGROUND,
                            detail = "browser_foreground"
                        )
                    }
                    val url = buildUrl(fetch.url, fetch.query, recipe.site)
                        ?: return EntryFetchOutcome.Failure(
                            FailureKind.OTHER_DOMAIN,
                            detail = "url_not_allowed"
                        )
                    val browser = recipe.browser.mergeOverride(fetch.browser)
                    when (
                        val rendered = renderer.render(
                            RenderRequest(url.toString(), browser, lane)
                        )
                    ) {
                        is RenderResult.Data -> return EntryFetchOutcome.Data(
                            text = rendered.text,
                            finalUrl = rendered.finalUrl ?: url.toString(),
                            status = 200,
                            contentType = null,
                            fetchedAt = clock.instant()
                        )

                        is RenderResult.Failed -> return EntryFetchOutcome.Failure(
                            rendered.kind,
                            rendered.retryAt,
                            rendered.detail
                        )
                    }
                }
            }
        }
        return last ?: EntryFetchOutcome.Failure(FailureKind.NETWORK, detail = "no_via")
    }

    private sealed interface TokenResult {
        data class Ok(val values: Map<String, String>) : TokenResult

        data class Failed(val detail: String) : TokenResult
    }

    private fun extractTokens(
        take: Map<String, Value>,
        data: EntryFetchOutcome.Data,
        deadline: ArticleDeadline
    ): TokenResult {
        val parsed = runCatching { json.parseToJsonElement(data.text.trim()) }.getOrNull()
        val source = if (parsed != null) {
            ExtractionSource.ofJson(parsed, data.finalUrl)
        } else {
            ExtractionSource.ofPage(data.text, data.finalUrl)
        }
        val values = LinkedHashMap<String, String>()
        for ((name, value) in take) {
            deadline.tick()
            val text = ExtractorReader.read(value, source)
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: return TokenResult.Failed("missing_token")
            values[name] = text
        }
        return TokenResult.Ok(values)
    }

    private class PrepareCache(private val nowMillis: () -> Long) {
        private data class Key(val sourceId: String, val fetch: Fetch, val take: Map<String, Value>)

        private data class Stored(val values: Map<String, String>, val expiresAt: Long)

        private val entries = ConcurrentHashMap<Key, Stored>()

        fun get(sourceId: String, fetch: Fetch, take: Map<String, Value>): Map<String, String>? {
            val key = Key(sourceId, fetch, take)
            val stored = entries[key] ?: return null
            if (stored.expiresAt <= nowMillis()) {
                entries.remove(key)
                return null
            }
            return stored.values
        }

        fun put(
            sourceId: String,
            fetch: Fetch,
            take: Map<String, Value>,
            values: Map<String, String>
        ) {
            if (entries.size >= 64) entries.clear()
            entries[Key(sourceId, fetch, take)] = Stored(
                values.toMap(),
                nowMillis() + PREPARE_TTL_MILLIS
            )
        }
    }

    private companion object {
        const val PREPARE_TTL_MILLIS = 10L * 60L * 1000L
    }
}
