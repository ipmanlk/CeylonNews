package xyz.navinda.ceylonnews.ingest.engine

import java.time.Clock
import xyz.navinda.ceylonnews.ingest.engine.fetch.ListFetcher
import xyz.navinda.ceylonnews.ingest.engine.list.CardRules
import xyz.navinda.ceylonnews.ingest.engine.list.ListPageReader
import xyz.navinda.ceylonnews.ingest.engine.list.ListRequests
import xyz.navinda.ceylonnews.ingest.engine.time.NetworkClock
import xyz.navinda.ceylonnews.ingest.net.HttpFetcher
import xyz.navinda.ceylonnews.ingest.net.RunBudget
import xyz.navinda.ceylonnews.ingest.recipe.History
import xyz.navinda.ceylonnews.ingest.recipe.Recipe
import xyz.navinda.ceylonnews.ingest.timeline.Cursor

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
    remainders: SitemapRemainderStore = MemorySitemapRemainderStore()
) : ListRunner {
    private val network = ListFetcher(http, renderer, clock, networkClock)
    private val reader = ListPageReader(network, dates)
    private val requests = ListRequests { network.now() }
    private val historyRunner = HistoryRunner(reader, remainders) { network.now() }

    override suspend fun latest(
        recipe: Recipe,
        sourceId: String,
        validators: Validators?,
        lane: Lane,
        listId: String?,
        budget: RunBudget
    ): ListResult {
        val request = requests.latest(recipe, sourceId, validators, lane, listId, budget)
            ?: return ListResult.Failed(FailureKind.NO_ITEMS, detail = "history_missing")
        val result = page(request)
        return when {
            result is ListResult.Page &&
                result.sitemap.isEmpty() &&
                result.items.all { it.rejected == CardRules.LINK_RULE } ->
                ListResult.Failed(FailureKind.NO_ITEMS, detail = "no_items")

            else -> result
        }
    }

    override suspend fun history(
        recipe: Recipe,
        sourceId: String,
        cursor: Cursor?,
        lane: Lane,
        listId: String?,
        budget: RunBudget
    ): ListResult {
        val pages = recipe.history as? History.Pages
            ?: return ListResult.Failed(FailureKind.NO_ITEMS, detail = "history_missing")
        val request = requests.history(recipe, sourceId, cursor, lane, listId, budget)
            ?: return ListResult.Failed(FailureKind.NO_ITEMS, detail = "history_missing")
        return historyRunner.run(request, pages.pager, cursor)
    }

    override suspend fun page(request: ListPageRequest): ListResult = reader.read(request)
}
