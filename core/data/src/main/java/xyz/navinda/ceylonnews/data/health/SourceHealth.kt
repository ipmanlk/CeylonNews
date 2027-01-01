package xyz.navinda.ceylonnews.data.health

import xyz.navinda.ceylonnews.data.catalog.CatalogPipeline
import xyz.navinda.ceylonnews.data.catalog.CatalogStatus
import xyz.navinda.ceylonnews.data.store.PipelineEntity
import xyz.navinda.ceylonnews.ingest.engine.FailureKind
import xyz.navinda.ceylonnews.ingest.recipe.ArticleSource
import xyz.navinda.ceylonnews.ingest.recipe.Fetch
import xyz.navinda.ceylonnews.ingest.recipe.Fill
import xyz.navinda.ceylonnews.ingest.recipe.History
import xyz.navinda.ceylonnews.ingest.recipe.Listing
import xyz.navinda.ceylonnews.ingest.recipe.Recipe
import xyz.navinda.ceylonnews.ingest.recipe.Via

/** What the settings screen says about one pipeline. */
enum class SourceHealthState {
    HEALTHY,
    STALE,
    FAILING,
    PAUSED,
    NEEDS_APP_OPEN,
    NEEDS_APP_UPDATE
}

/**
 * Decides a pipeline's health from the recipe the device runs and the refresh row it
 * keeps. A browser pipeline that is simply waiting for the app is not failing.
 */
object SourceHealthRules {
    fun state(
        pipeline: CatalogPipeline,
        row: PipelineEntity?,
        nowMillis: Long,
        appOpen: Boolean,
        userIntervalMinutes: Int,
        policyMinutes: Int,
        hostPaused: Boolean = false
    ): SourceHealthState {
        if (pipeline.status == CatalogStatus.NEEDS_UPDATE) {
            return SourceHealthState.NEEDS_APP_UPDATE
        }
        if (pipeline.status == CatalogStatus.PAUSED || hostPaused) {
            return SourceHealthState.PAUSED
        }
        val pausedUntil = row?.pausedUntil
        if (pausedUntil != null && pausedUntil > nowMillis) {
            return SourceHealthState.PAUSED
        }
        if (isFailing(row)) {
            return SourceHealthState.FAILING
        }
        val recipe = pipeline.recipe
        val needsBrowser = recipe != null && needsBrowser(recipe)
        val due = row?.nextDueAt?.let { it <= nowMillis } ?: true
        if (needsBrowser && !appOpen && due) {
            return SourceHealthState.NEEDS_APP_OPEN
        }
        val staleWindow = staleWindowMillis(recipe, policyMinutes, userIntervalMinutes)
        val lastOk = row?.lastOkAt
        if (lastOk != null) {
            return if (nowMillis - lastOk > staleWindow) {
                SourceHealthState.STALE
            } else {
                SourceHealthState.HEALTHY
            }
        }
        val overdueSince = row?.nextDueAt ?: return SourceHealthState.HEALTHY
        return if (nowMillis - overdueSince > staleWindow) {
            SourceHealthState.STALE
        } else {
            SourceHealthState.HEALTHY
        }
    }

    /** Two failures in a row, or one when the recipe itself is the problem. */
    private fun isFailing(row: PipelineEntity?): Boolean {
        val failures = row?.failures ?: 0
        if (failures <= 0) return false
        val kind = row?.failureKind?.lowercase()
        if (kind in PHONE_FAILURES) return false
        return failures >= 2 || kind in RECIPE_FAILURES
    }

    /** Stale only after three expected intervals or six hours, whichever is longer. */
    private fun staleWindowMillis(
        recipe: Recipe?,
        policyMinutes: Int,
        userIntervalMinutes: Int
    ): Long {
        val intervals = expectedIntervalMinutes(recipe, policyMinutes, userIntervalMinutes)
        return maxOf(intervals * STALE_INTERVAL_COUNT, MIN_STALE_WINDOW_MINUTES * MINUTE_MILLIS)
    }

    /** Whether a stored host pause covers any domain or host this recipe uses. */
    fun isHostPaused(recipe: Recipe?, pausedHosts: Iterable<String>): Boolean {
        if (recipe == null || pausedHosts.none()) return false
        return recipe.site.domains.plus(recipe.site.hosts.orEmpty()).any { name ->
            pausedHosts.any { paused -> hostsRelated(name, paused) }
        }
    }

    private fun hostsRelated(name: String, paused: String): Boolean {
        val site = name.trim().lowercase().trimEnd('.')
        val host = paused.trim().lowercase().trimEnd('.')
        if (site.isEmpty() || host.isEmpty()) return false
        return site == host || site.endsWith(".$host") || host.endsWith(".$site")
    }

    /** The longest interval any part of the recipe asks for. */
    fun expectedIntervalMinutes(
        recipe: Recipe?,
        policyMinutes: Int?,
        userMinutes: Int
    ): Long {
        var minutes = maxOf(userMinutes, policyMinutes ?: 0)
        val every = when (val listing = recipe?.latest) {
            is Listing.Own -> listing.everyMinutes
            is Listing.SameAsHistory -> listing.everyMinutes
            null -> 0
        }
        if (every > minutes) minutes = every
        return minutes.toLong() * 60_000L
    }

    /** Whether any request the pipeline makes needs the hidden browser. */
    fun needsBrowser(recipe: Recipe): Boolean =
        listingNeedsBrowser(recipe.latest) ||
            historyNeedsBrowser(recipe.history) ||
            recipe.article.from.any { articleSourceNeedsBrowser(it) }

    private fun listingNeedsBrowser(listing: Listing): Boolean = when (listing) {
        is Listing.SameAsHistory -> false

        is Listing.Own -> fetchNeedsBrowser(listing.fetch) ||
            listing.fill?.any { fillNeedsBrowser(it) } == true
    }

    private fun historyNeedsBrowser(history: History): Boolean = when (history) {
        is History.Missing -> false

        is History.Pages -> fetchNeedsBrowser(history.fetch) ||
            history.fill?.any { fillNeedsBrowser(it) } == true
    }

    private fun articleSourceNeedsBrowser(source: ArticleSource): Boolean =
        source.fetch?.let(::fetchNeedsBrowser) == true

    private fun fillNeedsBrowser(fill: Fill): Boolean = when (fill) {
        is Fill.FromPage -> false
        is Fill.FromListing -> fetchNeedsBrowser(fill.fetch)
    }

    private fun fetchNeedsBrowser(fetch: Fetch): Boolean =
        Via.BROWSER in fetch.via || fetch.prepare?.fetch?.let(::fetchNeedsBrowser) == true
}

private const val STALE_INTERVAL_COUNT = 3L
private const val MIN_STALE_WINDOW_MINUTES = 360L
private const val MINUTE_MILLIS = 60_000L
internal val PHONE_FAILURES = setOf("offline", "timeout", "network")
private val RECIPE_FAILURES = FailureKind.entries
    .filter { it.isRecipeProblem }
    .map { it.name.lowercase() }
    .toSet()
