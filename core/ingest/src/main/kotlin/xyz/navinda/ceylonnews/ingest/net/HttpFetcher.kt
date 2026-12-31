package xyz.navinda.ceylonnews.ingest.net

import java.time.Clock
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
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
    private val scheduler: RequestScheduler = RequestScheduler(
        nowMillis = { clock.millis() },
        wait = wait
    ),
    private val robotsPolicy: RobotsPolicy = RobotsPolicy(clock = clock),
    pauseStore: HostPauseStore = InMemoryHostPauseStore(),
    val historyStore: DailyHistoryStore = InMemoryDailyHistoryStore(),
    private val botChecks: BotChecks = BotChecks(),
    limits: ResponseLimits = ResponseLimits(),
    private val defaultHeaders: Map<String, String> = DEFAULT_HEADERS,
    /** The checks in use now, when they can change while the app runs. */
    private val currentBotChecks: () -> BotChecks = { botChecks }
) {
    private val transport = FetchTransport(
        baseClient = baseClient,
        clock = clock,
        wait = wait,
        scheduler = scheduler,
        pauseStore = pauseStore,
        limits = limits
    )

    private val inFlight = ConcurrentHashMap<String, SharedFlight>()

    /** When each host last answered with a security check, by the clock's milliseconds. */
    private val checkedHosts = ConcurrentHashMap<String, Long>()

    /**
     * Whether the host answered a plain request with a security check a short while ago.
     * Asking it again would only add another refused request to its log.
     */
    fun expectsBotCheck(url: String, site: Site): Boolean {
        val host = prepareUrl(url, site)?.host ?: return false
        val seenAt = checkedHosts[host] ?: return false
        if (clock.millis() - seenAt in 0 until BOT_CHECK_MEMORY_MILLIS) return true
        checkedHosts.remove(host, seenAt)
        return false
    }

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
        return fetchOwned(
            sourceId = sourceId,
            site = site,
            template = template,
            laneRequest = RequestScheduler.LaneRequest(lane),
            budget = budget,
            expected = expected,
            resource = resource
        )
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
        while (true) {
            val owned = CompletableDeferred<FetchResult>()
            val candidate = SharedFlight(owned, RequestScheduler.LaneRequest(lane))
            val existing = inFlight.putIfAbsent(key, candidate)
            if (existing != null) {
                scheduler.raiseLane(existing.laneRequest, lane)
                try {
                    return existing.result.await()
                } catch (cancelled: CancellationException) {
                    currentCoroutineContext().ensureActive()
                    continue
                } catch (error: Exception) {
                    return fetchException(error)
                }
            }
            try {
                val result = fetchOwned(
                    sourceId = sourceId,
                    site = site,
                    template = template,
                    laneRequest = candidate.laneRequest,
                    budget = budget,
                    expected = expected,
                    resource = resource
                )
                owned.complete(result)
                return result
            } catch (cancelled: CancellationException) {
                inFlight.remove(key, candidate)
                owned.cancel(cancelled)
                throw cancelled
            } catch (error: Exception) {
                val failed = fetchException(error)
                owned.complete(failed)
                return failed
            } finally {
                inFlight.remove(key, candidate)
            }
        }
    }

    private fun fetchException(error: Exception): FetchResult.Failed = FetchResult.Failed(
        FailureKind.NETWORK,
        detail = error.message ?: error.javaClass.simpleName
    )

    private suspend fun fetchOwned(
        sourceId: String,
        site: Site,
        template: RequestTemplate,
        laneRequest: RequestScheduler.LaneRequest,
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
                laneRequest = laneRequest,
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
        laneRequest: RequestScheduler.LaneRequest,
        budget: RunBudget,
        expected: ExpectedContent,
        resource: FetchResource
    ): FetchResult {
        val requestedHost = template.url.host
        var current = template
        var redirects = 0
        while (true) {
            val scope = HostScope.of(current.url.host, sourceId)
            transport.pauseFailure(scope)?.let { return it }
            val decision = robotsPolicy.decision(
                targetUrl = current.url.toString(),
                ignored = site.robots?.ignore == true,
                download = { robotsUrl ->
                    downloadRobots(
                        robotsUrl = robotsUrl,
                        sourceId = sourceId,
                        site = site,
                        laneRequest = laneRequest,
                        budget = budget,
                        defaults = defaultHeaders,
                        transport = transport,
                        clock = clock
                    )
                }
            )
            transport.pauseFailure(scope)?.let { return it }
            if (!decision.allowed) {
                decision.failure?.let { return it }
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
                laneRequest = laneRequest,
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
                    // A security check can answer with a redirect status, no address and its own
                    // page, so an answer without an address is read like any other.
                    val location = outcome.headers["Location"]
                    if (isRedirectStatus(status) && location != null) {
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
                    val contentType = outcome.headers["Content-Type"]
                    val body = outcome.body
                    if (botCheckMatches(body, contentType, site)) {
                        val now = clock.millis()
                        checkedHosts[current.url.host] = now
                        checkedHosts[requestedHost] = now
                        return FetchResult.Failed(FailureKind.BOT_CHECK, detail = "bot_check")
                    }
                    if (status !in 200..299) {
                        return FetchResult.Failed(
                            kind = FailureKind.HTTP,
                            detail = "status_$status",
                            status = status,
                            bodyText = decodeBody(body, contentType, site.charset)
                        )
                    }
                    if (!contentTypeMatches(expected, contentType, body, site.charset)) {
                        return FetchResult.Failed(FailureKind.WRONG_TYPE, detail = "content_type")
                    }
                    checkedHosts.remove(current.url.host)
                    checkedHosts.remove(requestedHost)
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

    private fun botCheckMatches(body: ByteArray, contentType: String?, site: Site): Boolean {
        val sampleBytes = body.copyOf(minOf(body.size, BOT_CHECK_SNIFF_BYTES))
        val sampleText = decodeBody(sampleBytes, contentType, site.charset)
        return currentBotChecks().matches(sampleText)
    }

    private data class SharedFlight(
        val result: CompletableDeferred<FetchResult>,
        val laneRequest: RequestScheduler.LaneRequest
    )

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
        private const val BOT_CHECK_MEMORY_MILLIS = 6L * 60 * 60 * 1_000
    }
}
