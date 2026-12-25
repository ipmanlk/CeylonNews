package xyz.navinda.ceylonnews.ingest.net

import java.time.Clock
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import okhttp3.OkHttpClient
import xyz.navinda.ceylonnews.ingest.engine.FailureKind
import xyz.navinda.ceylonnews.ingest.engine.Lane
import xyz.navinda.ceylonnews.ingest.engine.Validators
import xyz.navinda.ceylonnews.ingest.recipe.Fetch
import xyz.navinda.ceylonnews.ingest.recipe.HttpMethod
import xyz.navinda.ceylonnews.ingest.recipe.Site

/**
 * The single HTTP path. It admits requests through [RequestScheduler], checks
 * robots rules on every address, follows redirects inside the site, applies host
 * pauses and run budgets, and validates the answer before the caller parses it.
 */
class HttpFetcher(
    baseClient: OkHttpClient = createDefaultClient(),
    private val clock: Clock = Clock.systemUTC(),
    private val wait: suspend (Long) -> Unit = { delay(it) },
    scheduler: RequestScheduler = RequestScheduler(
        nowMillis = { clock.millis() },
        wait = wait
    ),
    private val robotsPolicy: RobotsPolicy = RobotsPolicy(clock = clock),
    pauseStore: HostPauseStore = InMemoryHostPauseStore(),
    val historyStore: DailyHistoryStore = InMemoryDailyHistoryStore(),
    private val botChecks: BotChecks = BotChecks(),
    limits: ResponseLimits = ResponseLimits(),
    private val defaultHeaders: Map<String, String> = DEFAULT_HEADERS
) {
    private val transport = FetchTransport(
        baseClient = baseClient,
        clock = clock,
        wait = wait,
        scheduler = scheduler,
        pauseStore = pauseStore,
        limits = limits
    )

    private val inFlight = ConcurrentHashMap<String, CompletableDeferred<FetchResult>>()

    suspend fun fetch(
        sourceId: String,
        site: Site,
        request: Fetch,
        lane: Lane,
        budget: RunBudget,
        expected: ExpectedContent = ExpectedContent.ANY,
        resource: FetchResource = FetchResource.PAGE,
        validators: Validators? = null
    ): FetchResult {
        val template = fetchTemplate(request, site, defaultHeaders, validators)
            ?: return FetchResult.Failed(FailureKind.OTHER_DOMAIN, detail = "url_not_allowed")
        val scope = HostScope.of(template.url.host, sourceId)
        transport.pauseFailure(scope)?.let { return it }
        if (template.method == HttpMethod.GET) {
            return fetchShared(sourceId, site, template, lane, budget, expected, resource)
        }
        return fetchOwned(sourceId, site, template, lane, budget, expected, resource)
    }

    private suspend fun fetchShared(
        sourceId: String,
        site: Site,
        template: RequestTemplate,
        lane: Lane,
        budget: RunBudget,
        expected: ExpectedContent,
        resource: FetchResource
    ): FetchResult {
        val key = shareKey(sourceId, template, expected, resource)
        val owned = CompletableDeferred<FetchResult>()
        val existing = inFlight.putIfAbsent(key, owned)
        if (existing != null) return awaitShared(existing)
        return try {
            val result = fetchOwned(sourceId, site, template, lane, budget, expected, resource)
            owned.complete(result)
            result
        } catch (cancelled: CancellationException) {
            owned.cancel(cancelled)
            throw cancelled
        } catch (error: Exception) {
            val failed = FetchResult.Failed(
                FailureKind.NETWORK,
                detail = error.message ?: error.javaClass.simpleName
            )
            owned.complete(failed)
            failed
        } finally {
            inFlight.remove(key, owned)
        }
    }

    private suspend fun awaitShared(shared: CompletableDeferred<FetchResult>): FetchResult =
        try {
            shared.await()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            FetchResult.Failed(
                FailureKind.NETWORK,
                detail = error.message ?: error.javaClass.simpleName
            )
        }

    private suspend fun fetchOwned(
        sourceId: String,
        site: Site,
        template: RequestTemplate,
        lane: Lane,
        budget: RunBudget,
        expected: ExpectedContent,
        resource: FetchResource
    ): FetchResult {
        var attempt = 0
        while (true) {
            attempt++
            val result = executeChecked(
                sourceId = sourceId,
                site = site,
                template = template,
                lane = lane,
                budget = budget,
                expected = expected,
                resource = resource
            )
            if (result is FetchResult.Failed &&
                result.kind == FailureKind.WRONG_TYPE &&
                attempt < WRONG_TYPE_ATTEMPTS
            ) {
                wait(WRONG_TYPE_RETRY_MILLIS)
                continue
            }
            return result
        }
    }

    private suspend fun executeChecked(
        sourceId: String,
        site: Site,
        template: RequestTemplate,
        lane: Lane,
        budget: RunBudget,
        expected: ExpectedContent,
        resource: FetchResource
    ): FetchResult {
        var current = template
        var redirects = 0
        while (true) {
            val scope = HostScope.of(current.url.host, sourceId)
            transport.pauseFailure(scope)?.let { return it }
            var budgetFailure: FetchResult.Failed? = null
            val decision = robotsPolicy.decision(
                targetUrl = current.url.toString(),
                ignored = site.robots?.ignore == true,
                download = { robotsUrl ->
                    val downloaded = downloadRobots(
                        robotsUrl = robotsUrl,
                        sourceId = sourceId,
                        site = site,
                        lane = lane,
                        budget = budget
                    )
                    if (downloaded is FetchResult.Failed &&
                        downloaded.kind == FailureKind.TOO_LARGE
                    ) {
                        budgetFailure = downloaded
                    }
                    downloaded
                }
            )
            transport.pauseFailure(scope)?.let { return it }
            if (!decision.allowed) {
                budgetFailure?.let { return it }
                return FetchResult.Failed(
                    FailureKind.ROBOTS,
                    retryAt = decision.retryAt,
                    detail = "robots_disallowed"
                )
            }
            val recipeDelay = (site.robots?.delayMs ?: 0).toLong().coerceAtLeast(0)
            val extraDelay = maxOf(decision.crawlDelayMillis, recipeDelay)
            val outcome = transport.executeWithRetry(
                template = current,
                scope = scope,
                lane = lane,
                extraDelayMillis = extraDelay,
                budget = budget,
                resource = resource
            )
            when (outcome) {
                is FetchTransport.AttemptOutcome.Failure -> return FetchResult.Failed(
                    kind = outcome.kind,
                    retryAt = outcome.retryAt,
                    detail = outcome.detail
                )

                is FetchTransport.AttemptOutcome.Response -> {
                    val status = outcome.status
                    if (status == 304) return FetchResult.NotModified
                    if (isRedirectStatus(status)) {
                        val location = outcome.headers["Location"]
                            ?: return FetchResult.Failed(
                                FailureKind.HTTP,
                                detail = "status_$status"
                            )
                        if (redirects >= MAX_REDIRECTS) {
                            return FetchResult.Failed(
                                FailureKind.OTHER_DOMAIN,
                                detail = "redirect_limit"
                            )
                        }
                        val resolved = current.url.resolve(location)
                            ?: return FetchResult.Failed(
                                FailureKind.OTHER_DOMAIN,
                                detail = "redirect_url"
                            )
                        val target = prepareUrl(resolved.toString(), site)
                            ?: return FetchResult.Failed(
                                FailureKind.OTHER_DOMAIN,
                                detail = "redirect_host"
                            )
                        current = redirectTemplate(current, target, status)
                        redirects++
                        continue
                    }
                    if (status == 429 ||
                        (status == 503 && outcome.headers["Retry-After"] != null)
                    ) {
                        return transport.pauseForRateLimit(
                            scope,
                            status,
                            outcome.headers["Retry-After"]
                        )
                    }
                    if (status !in 200..299) {
                        return FetchResult.Failed(FailureKind.HTTP, detail = "status_$status")
                    }
                    val body = outcome.body
                    val text = decodeBody(body, outcome.headers["Content-Type"], site.charset)
                    if (botChecks.matches(text)) {
                        return FetchResult.Failed(FailureKind.BOT_CHECK, detail = "bot_check")
                    }
                    if (!contentTypeMatches(expected, outcome.headers["Content-Type"], body)) {
                        return FetchResult.Failed(FailureKind.WRONG_TYPE, detail = "content_type")
                    }
                    return FetchResult.Success(
                        url = current.url.toString(),
                        status = status,
                        headers = outcome.headers,
                        body = body,
                        fetchedAt = clock.instant()
                    )
                }
            }
        }
    }

    private suspend fun downloadRobots(
        robotsUrl: String,
        sourceId: String,
        site: Site,
        lane: Lane,
        budget: RunBudget
    ): FetchResult {
        val template = fetchTemplate(
            fetch = Fetch(url = robotsUrl),
            site = site,
            defaults = defaultHeaders,
            validators = null
        ) ?: return FetchResult.Failed(FailureKind.OTHER_DOMAIN, detail = "robots_url")
        var current = template
        var redirects = 0
        while (true) {
            val scope = HostScope.of(current.url.host, sourceId)
            transport.pauseFailure(scope)?.let { return it }
            val outcome = transport.executeWithRetry(
                template = current,
                scope = scope,
                lane = lane,
                extraDelayMillis = 0,
                budget = budget,
                resource = FetchResource.PAGE
            )
            when (outcome) {
                is FetchTransport.AttemptOutcome.Failure -> return FetchResult.Failed(
                    kind = outcome.kind,
                    retryAt = outcome.retryAt,
                    detail = outcome.detail
                )

                is FetchTransport.AttemptOutcome.Response -> {
                    val status = outcome.status
                    if (isRedirectStatus(status)) {
                        val location = outcome.headers["Location"]
                        if (location != null) {
                            if (redirects >= MAX_REDIRECTS) {
                                return FetchResult.Failed(
                                    FailureKind.OTHER_DOMAIN,
                                    detail = "redirect_limit"
                                )
                            }
                            val resolved = current.url.resolve(location)
                                ?: return FetchResult.Failed(
                                    FailureKind.OTHER_DOMAIN,
                                    detail = "redirect_url"
                                )
                            val target = prepareUrl(resolved.toString(), site)
                                ?: return FetchResult.Failed(
                                    FailureKind.OTHER_DOMAIN,
                                    detail = "redirect_host"
                                )
                            current = redirectTemplate(current, target, status)
                            redirects++
                            continue
                        }
                    }
                    if (status == 429 ||
                        (status == 503 && outcome.headers["Retry-After"] != null)
                    ) {
                        return transport.pauseForRateLimit(
                            scope,
                            status,
                            outcome.headers["Retry-After"]
                        )
                    }
                    return FetchResult.Success(
                        url = current.url.toString(),
                        status = status,
                        headers = outcome.headers,
                        body = outcome.body,
                        fetchedAt = clock.instant()
                    )
                }
            }
        }
    }

    companion object {
        val DEFAULT_HEADERS: Map<String, String> = mapOf(
            "User-Agent" to "CeylonNews/1.0",
            "Accept" to "text/html,application/xhtml+xml,application/xml;q=0.9," +
                "application/json;q=0.8,*/*;q=0.5",
            "Accept-Language" to "en,si;q=0.8,ta;q=0.7",
            "X-Ceylon-News" to "1"
        )

        private const val WRONG_TYPE_ATTEMPTS = 2
        private const val WRONG_TYPE_RETRY_MILLIS = 2_000L
        private const val MAX_REDIRECTS = 10
    }
}
