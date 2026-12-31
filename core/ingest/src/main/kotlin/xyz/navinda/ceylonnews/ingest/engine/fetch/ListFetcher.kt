package xyz.navinda.ceylonnews.ingest.engine.fetch

import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.Json
import okhttp3.Headers
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import xyz.navinda.ceylonnews.ingest.engine.FailureKind
import xyz.navinda.ceylonnews.ingest.engine.Lane
import xyz.navinda.ceylonnews.ingest.engine.PageRenderer
import xyz.navinda.ceylonnews.ingest.engine.RenderRequest
import xyz.navinda.ceylonnews.ingest.engine.RenderResult
import xyz.navinda.ceylonnews.ingest.engine.Validators
import xyz.navinda.ceylonnews.ingest.engine.extract.ExtractionSource
import xyz.navinda.ceylonnews.ingest.engine.extract.ExtractorReader
import xyz.navinda.ceylonnews.ingest.engine.time.NetworkClock
import xyz.navinda.ceylonnews.ingest.net.ExpectedContent
import xyz.navinda.ceylonnews.ingest.net.FetchResource
import xyz.navinda.ceylonnews.ingest.net.FetchResult
import xyz.navinda.ceylonnews.ingest.net.HttpFetcher
import xyz.navinda.ceylonnews.ingest.net.RunBudget
import xyz.navinda.ceylonnews.ingest.net.buildUrl
import xyz.navinda.ceylonnews.ingest.recipe.Browser
import xyz.navinda.ceylonnews.ingest.recipe.Fetch
import xyz.navinda.ceylonnews.ingest.recipe.HttpMethod
import xyz.navinda.ceylonnews.ingest.recipe.Prepare
import xyz.navinda.ceylonnews.ingest.recipe.Site
import xyz.navinda.ceylonnews.ingest.recipe.Value
import xyz.navinda.ceylonnews.ingest.recipe.Via
import xyz.navinda.ceylonnews.ingest.recipe.mergeOverride

/**
 * The one network path for lists and story pages: placeholders, prepare values,
 * `via` attempts, the browser only in the foreground and only after a bot check, and
 * a date anchored on the answer's own `Date` header.
 */
internal class ListFetcher(
    private val http: HttpFetcher?,
    private val renderer: PageRenderer?,
    private val clock: Clock,
    networkClock: NetworkClock = NetworkClock()
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val clockLock = Any()
    private val prepareLock = Any()
    private val prepareCache = object : LinkedHashMap<PrepareKey, Captured>() {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<PrepareKey, Captured>?
        ): Boolean =
            size > MAX_PREPARE_ENTRIES
    }
    private var networkClock = networkClock

    /** The current corrected time, used to build a dated page address. */
    fun now(): Instant = synchronized(clockLock) { networkClock }.now(clock.instant())

    suspend fun fetch(
        fetch: Fetch,
        values: Map<String, String>,
        sourceId: String,
        site: Site,
        browser: Browser,
        lane: Lane,
        budget: RunBudget,
        validators: Validators?,
        expected: ExpectedContent,
        resource: FetchResource,
        tick: () -> Unit = {},
        tokenWork: suspend (() -> Map<String, String>) -> Map<String, String> = { block ->
            block()
        }
    ): FetchOutcome {
        if (fetch.prepare?.fetch?.prepare != null) {
            return FetchOutcome.Failed(FailureKind.WRONG_TYPE, detail = "nested_prepare")
        }
        val captured = capture(
            fetch.prepare, values, sourceId, site, browser, lane, budget, tick, tokenWork
        )
        if (captured is PrepareOutcome.Failed) {
            return FetchOutcome.Failed(captured.kind, captured.retryAt, captured.detail)
        }
        val taken = (captured as PrepareOutcome.Values)
        val expanded = Placeholders.expand(fetch, values + taken.values)
        val outcome = attempt(
            expanded, browser, sourceId, site, lane, budget, validators, expected, resource
        )
        if (!taken.fromCache || !staleToken(outcome)) return outcome
        forget(taken.cacheKey)
        val fresh = capture(
            fetch.prepare, values, sourceId, site, browser, lane, budget, tick, tokenWork
        )
        if (fresh is PrepareOutcome.Failed) {
            return FetchOutcome.Failed(fresh.kind, fresh.retryAt, fresh.detail)
        }
        val retried = Placeholders.expand(fetch, values + (fresh as PrepareOutcome.Values).values)
        return attempt(
            retried, browser, sourceId, site, lane, budget, validators, expected, resource
        )
    }

    private suspend fun attempt(
        fetch: Fetch,
        browser: Browser,
        sourceId: String,
        site: Site,
        lane: Lane,
        budget: RunBudget,
        validators: Validators?,
        expected: ExpectedContent,
        resource: FetchResource
    ): FetchOutcome {
        val ways = fetch.via.ifEmpty { listOf(Via.HTTP) }
        var botCheck: FetchOutcome.Failed? = null
        var lastFailure: FetchOutcome.Failed? = null
        ways.forEach { via ->
            currentCoroutineContext().ensureActive()
            when (via) {
                Via.HTTP -> {
                    val client = http
                        ?: return FetchOutcome.Failed(
                            FailureKind.NETWORK,
                            detail = "no_fetcher"
                        )
                    if (Via.BROWSER in ways && client.expectsBotCheck(fetch.url, site)) {
                        botCheck = FetchOutcome.Failed(FailureKind.BOT_CHECK, detail = "bot_check")
                        return@forEach
                    }
                    val result = client.fetch(
                        sourceId = sourceId,
                        site = site,
                        request = fetch,
                        lane = lane,
                        budget = budget,
                        expected = expected,
                        resource = resource,
                        validators = validators
                    )
                    when (result) {
                        is FetchResult.Success -> return FetchOutcome.Success(
                            successAnswer(result, site.charset)
                        )

                        FetchResult.NotModified -> return when {
                            validators != null -> FetchOutcome.NotModified
                            else -> FetchOutcome.Failed(FailureKind.HTTP, detail = "status_304")
                        }

                        is FetchResult.Failed -> {
                            val failed = FetchOutcome.Failed(
                                result.kind,
                                result.retryAt,
                                result.detail ?: result.status?.toString(),
                                result.status,
                                result.bodyText
                            )
                            if (result.kind == FailureKind.BOT_CHECK) {
                                botCheck = failed
                                lastFailure = failed
                            } else if (botCheck == null) {
                                return failed
                            }
                        }
                    }
                }

                Via.BROWSER -> {
                    if (fetch.method != HttpMethod.GET) {
                        return FetchOutcome.Failed(
                            FailureKind.WRONG_TYPE,
                            detail = "browser_post"
                        )
                    }
                    val pageRenderer = renderer
                    if (pageRenderer == null || !foreground(lane)) {
                        return FetchOutcome.Failed(
                            FailureKind.NEEDS_FOREGROUND,
                            detail = "browser_foreground"
                        )
                    }
                    val address = buildUrl(fetch.url, fetch.query, site)
                        ?: return FetchOutcome.Failed(
                            FailureKind.OTHER_DOMAIN,
                            detail = "url_not_allowed"
                        )
                    val settings = browser.mergeOverride(fetch.browser)
                    when (
                        val rendered = pageRenderer.render(
                            RenderRequest(address.toString(), settings, lane, sourceId)
                        )
                    ) {
                        is RenderResult.Data -> {
                            val phoneNow = clock.instant()
                            return FetchOutcome.Success(
                                FetchAnswer(
                                    text = rendered.text,
                                    finalUrl = rendered.finalUrl ?: address.toString(),
                                    status = 200,
                                    headers = null,
                                    fetchedAt = phoneNow,
                                    answerNow = synchronized(clockLock) {
                                        networkClock.now(phoneNow)
                                    }
                                )
                            )
                        }

                        is RenderResult.Failed -> return FetchOutcome.Failed(
                            rendered.kind,
                            rendered.retryAt,
                            rendered.detail
                        )
                    }
                }
            }
        }
        return botCheck ?: lastFailure ?: FetchOutcome.Failed(
            FailureKind.WRONG_TYPE,
            detail = "via_exhausted"
        )
    }

    private fun successAnswer(result: FetchResult.Success, charset: String?): FetchAnswer {
        val phoneNow = result.fetchedAt
        val header = result.headers.dateInstant()
        val host = result.url.toHttpUrlOrNull()?.host
        val age = result.headers.ageSeconds()
        val answerNow = synchronized(clockLock) {
            if (host != null && header != null) {
                networkClock = networkClock.observe(host, header, phoneNow, age)
            }
            networkClock.answerNow(header, phoneNow)
        }
        return FetchAnswer(
            text = result.bodyText(charset),
            finalUrl = result.url,
            status = result.status,
            headers = result.headers,
            fetchedAt = phoneNow,
            answerNow = answerNow
        )
    }

    private suspend fun capture(
        prepare: Prepare?,
        values: Map<String, String>,
        sourceId: String,
        site: Site,
        browser: Browser,
        lane: Lane,
        budget: RunBudget,
        tick: () -> Unit,
        tokenWork: suspend (() -> Map<String, String>) -> Map<String, String>
    ): PrepareOutcome {
        if (prepare == null) return PrepareOutcome.Values(emptyMap())
        val expanded = Placeholders.expand(prepare.fetch, values)
        val key = PrepareKey(sourceId, expanded, prepare.take)
        val cached = cachedPrepare(key)
        if (cached != null) {
            return PrepareOutcome.Values(cached.values, key, fromCache = true)
        }
        val outcome = attempt(
            expanded,
            browser,
            sourceId,
            site,
            lane,
            budget,
            validators = null,
            expected = ANY_PREPARE_CONTENT,
            resource = FetchResource.PAGE
        )
        if (outcome is FetchOutcome.Failed) {
            return PrepareOutcome.Failed(outcome.kind, outcome.retryAt, outcome.detail)
        }
        if (outcome !is FetchOutcome.Success) {
            return PrepareOutcome.Failed(FailureKind.WRONG_TYPE, detail = "prepare_not_modified")
        }
        val answer = outcome.answer
        val source = answerSource(answer.text, answer.finalUrl)
        val taken = tokenWork {
            prepare.take.mapValues { (_, value) ->
                tick()
                ExtractorReader.read(value, source)?.trim().orEmpty()
            }
        }
        if (taken.values.any { it.isEmpty() }) {
            return PrepareOutcome.Failed(FailureKind.WRONG_TYPE, detail = "missing_token")
        }
        rememberPrepare(key, Captured(taken, clock.instant()))
        return PrepareOutcome.Values(taken, key)
    }

    private fun cachedPrepare(key: PrepareKey): Captured? = synchronized(prepareLock) {
        prepareCache[key]?.takeIf { it.at.isAfter(clock.instant().minus(PREPARE_TTL)) }
    }

    private fun rememberPrepare(key: PrepareKey, captured: Captured) =
        synchronized(prepareLock) {
            prepareCache[key] = captured
        }

    private fun forget(key: PrepareKey?) = synchronized(prepareLock) {
        if (key != null) prepareCache.remove(key)
    }

    private fun staleToken(outcome: FetchOutcome): Boolean =
        outcome is FetchOutcome.Failed &&
            (
                outcome.kind == FailureKind.WRONG_TYPE ||
                    outcome.detail == "status_401" ||
                    outcome.detail == "status_403"
                )

    private fun answerSource(text: String, address: String): ExtractionSource {
        val trimmed = text.trim()
        val value = runCatching { json.parseToJsonElement(trimmed) }.getOrNull()
        return if (value != null) {
            ExtractionSource.ofJson(value, address)
        } else {
            ExtractionSource.ofPage(text, address)
        }
    }

    private fun foreground(lane: Lane): Boolean = lane != Lane.BACKGROUND

    private fun Headers.dateInstant(): Instant? {
        val text = this["Date"] ?: return null
        return runCatching {
            ZonedDateTime.parse(text, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant()
        }.getOrNull()
    }

    private fun Headers.ageSeconds(): Long =
        (this["Age"]?.trim()?.toLongOrNull() ?: 0L).coerceAtLeast(0L)

    private data class PrepareKey(
        val sourceId: String,
        val fetch: Fetch,
        val take: Map<String, Value>
    )

    private data class Captured(val values: Map<String, String>, val at: Instant)

    private sealed interface PrepareOutcome {
        data class Values(
            val values: Map<String, String>,
            val cacheKey: PrepareKey? = null,
            val fromCache: Boolean = false
        ) : PrepareOutcome

        data class Failed(
            val kind: FailureKind,
            val retryAt: Instant? = null,
            val detail: String? = null
        ) : PrepareOutcome
    }

    private companion object {
        const val MAX_PREPARE_ENTRIES = 64
        val PREPARE_TTL: Duration = Duration.ofMinutes(10)
        val ANY_PREPARE_CONTENT: ExpectedContent = ExpectedContent.ANY
    }
}
