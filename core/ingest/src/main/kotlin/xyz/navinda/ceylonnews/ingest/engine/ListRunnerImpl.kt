package xyz.navinda.ceylonnews.ingest.engine

import java.time.Clock
import java.time.LocalDate
import xyz.navinda.ceylonnews.ingest.engine.fetch.ListFetcher
import xyz.navinda.ceylonnews.ingest.engine.fetch.Placeholders
import xyz.navinda.ceylonnews.ingest.engine.list.CardRules
import xyz.navinda.ceylonnews.ingest.engine.list.ListPageReader
import xyz.navinda.ceylonnews.ingest.engine.list.ListRequests
import xyz.navinda.ceylonnews.ingest.engine.time.NetworkClock
import xyz.navinda.ceylonnews.ingest.net.HttpFetcher
import xyz.navinda.ceylonnews.ingest.net.RunBudget
import xyz.navinda.ceylonnews.ingest.recipe.DateStep
import xyz.navinda.ceylonnews.ingest.recipe.History
import xyz.navinda.ceylonnews.ingest.recipe.Listing
import xyz.navinda.ceylonnews.ingest.recipe.Pager
import xyz.navinda.ceylonnews.ingest.recipe.Recipe
import xyz.navinda.ceylonnews.ingest.timeline.Cursor
import xyz.navinda.ceylonnews.ingest.timeline.DatePeriod

/**
 * Fetches one list answer and turns every card into a story: full address, link rules,
 * keys, tidied text, checks, duplicates and fill. An answer's own `Date` header is the
 * time its relative dates are read against. Older pages use the recipe's pager and
 * report the next place to continue from.
 */
class ListRunnerImpl(
    private val http: HttpFetcher,
    renderer: PageRenderer,
    private val dates: ListDateFactory,
    clock: Clock = Clock.systemUTC(),
    networkClock: NetworkClock = NetworkClock(),
    remainders: SitemapRemainderStore = MemorySitemapRemainderStore(),
    lookup: FillLookup = FillLookup.NONE
) : ListRunner {
    private val network = ListFetcher(http, renderer, clock, networkClock)
    private val reader = ListPageReader(network, dates, lookup)
    private val requests = ListRequests { network.now() }
    private val historyRunner = HistoryRunner(reader, remainders) { network.now() }

    override suspend fun latest(
        recipe: Recipe,
        sourceId: String,
        validators: Validators?,
        lane: Lane,
        listId: String?,
        budget: RunBudget,
        pipelineId: String?
    ): ListResult {
        val request = requests.latest(
            recipe,
            sourceId,
            validators,
            lane,
            listId,
            budget,
            pipelineId
        ) ?: return ListResult.Failed(FailureKind.NO_ITEMS, detail = "history_missing")
        val dated = datedRequest(recipe, request)
        val first = page(request)
        if (dated == null) return finished(first, null)
        val (pager, day) = dated
        val zone = Placeholders.recipeZone(recipe)
        val days = daysOf(pager)
        val current = finished(
            first.dateMissing(),
            DatePeriod.of(day, days, zone)
        )
        if (current !is ListResult.Missing) {
            return current
        }
        val previousDay = Placeholders.previousDate(pager, day)
        val previous = page(
            request.copy(
                values = request.values + Placeholders.dateValues(previousDay),
                validators = null
            )
        ).dateMissing()
        return when (previous) {
            is ListResult.Missing ->
                ListResult.Missing(current.status, current.detail)

            is ListResult.Page -> finished(
                previous,
                DatePeriod.of(previousDay, days, zone).copy(previous = true)
            )

            else -> previous
        }
    }

    /** The date pager and issue day a same-as-history newest request reads, if any. */
    private fun datedRequest(
        recipe: Recipe,
        request: ListPageRequest
    ): Pair<Pager.Date, LocalDate>? {
        val pager = when (recipe.latest) {
            is Listing.SameAsHistory ->
                (recipe.history as? History.Pages)?.pager as? Pager.Date

            is Listing.Own -> null
        } ?: return null
        val day = Placeholders.requestedDate(request.values) ?: return null
        return pager to day
    }

    private fun daysOf(pager: Pager.Date): Int =
        if (pager.step == DateStep.WEEK) 7 else 1

    /** A dated address that refused the issue as absent, or the answer unchanged. */
    private fun ListResult.dateMissing(): ListResult =
        if (this is ListResult.Failed && status in DATE_MISSING_STATUSES) {
            ListResult.Missing(status, detail)
        } else {
            this
        }

    /**
     * Tags a dated page with its period and turns a page whose cards all failed a link
     * rule into a failure. A dated page with no entries at all is a missing issue: one
     * page cannot tell an empty issue from a selector that stopped matching.
     */
    private fun finished(result: ListResult, period: DatePeriod?): ListResult {
        val page = result as? ListResult.Page ?: return result
        if (page.sitemap.isNotEmpty()) return result
        val tagged = if (period != null) page.copy(period = period) else page
        if (period != null && tagged.answerItems == 0) {
            return ListResult.Missing(detail = DATE_EMPTY_DETAIL)
        }
        return if (tagged.items.all { it.rejected == CardRules.LINK_RULE }) {
            ListResult.Failed(FailureKind.NO_ITEMS, detail = "no_items")
        } else {
            tagged
        }
    }

    override suspend fun history(
        recipe: Recipe,
        sourceId: String,
        cursor: Cursor?,
        lane: Lane,
        listId: String?,
        budget: RunBudget,
        pipelineId: String?
    ): ListResult {
        val pages = recipe.history as? History.Pages
            ?: return ListResult.Failed(FailureKind.NO_ITEMS, detail = "history_missing")
        val request = requests.history(
            recipe,
            sourceId,
            cursor,
            lane,
            listId,
            budget,
            pipelineId
        ) ?: return ListResult.Failed(FailureKind.NO_ITEMS, detail = "history_missing")
        return historyRunner.run(request, pages.pager, cursor)
    }

    override suspend fun page(request: ListPageRequest): ListResult = reader.read(request)
}
