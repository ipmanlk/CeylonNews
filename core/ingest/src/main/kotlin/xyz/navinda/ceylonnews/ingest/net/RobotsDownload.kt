package xyz.navinda.ceylonnews.ingest.net

import java.time.Clock
import xyz.navinda.ceylonnews.ingest.engine.FailureKind
import xyz.navinda.ceylonnews.ingest.recipe.Fetch
import xyz.navinda.ceylonnews.ingest.recipe.Site

internal suspend fun downloadRobots(
    robotsUrl: String,
    sourceId: String,
    site: Site,
    laneRequest: RequestScheduler.LaneRequest,
    budget: RunBudget,
    defaults: Map<String, String>,
    transport: FetchTransport,
    clock: Clock
): FetchResult {
    val template = fetchTemplate(
        fetch = Fetch(url = robotsUrl),
        site = site,
        defaults = defaults,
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
            laneRequest = laneRequest,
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

private const val MAX_REDIRECTS = 10
