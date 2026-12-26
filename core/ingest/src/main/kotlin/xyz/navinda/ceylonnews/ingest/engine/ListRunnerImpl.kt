package xyz.navinda.ceylonnews.ingest.engine

import java.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import xyz.navinda.ceylonnews.ingest.engine.fetch.FetchAnswer
import xyz.navinda.ceylonnews.ingest.engine.fetch.FetchOutcome
import xyz.navinda.ceylonnews.ingest.engine.fetch.ListFetcher
import xyz.navinda.ceylonnews.ingest.engine.list.CardRules
import xyz.navinda.ceylonnews.ingest.engine.list.LinkRules
import xyz.navinda.ceylonnews.ingest.engine.list.ListAnswerRules
import xyz.navinda.ceylonnews.ingest.engine.list.ListFill
import xyz.navinda.ceylonnews.ingest.engine.list.ListItems
import xyz.navinda.ceylonnews.ingest.engine.list.ListParser
import xyz.navinda.ceylonnews.ingest.engine.list.ListRequests
import xyz.navinda.ceylonnews.ingest.engine.time.NetworkClock
import xyz.navinda.ceylonnews.ingest.net.FetchResource
import xyz.navinda.ceylonnews.ingest.net.HttpFetcher
import xyz.navinda.ceylonnews.ingest.net.RunBudget
import xyz.navinda.ceylonnews.ingest.recipe.Recipe
import xyz.navinda.ceylonnews.ingest.timeline.Cursor

/**
 * Fetches one list answer and turns every card into a story: full address, link rules,
 * keys, tidied text, checks, duplicates and fill. An answer's own `Date` header is the
 * time its relative dates are read against.
 */
class ListRunnerImpl(
    private val http: HttpFetcher,
    renderer: PageRenderer,
    private val dates: ListDateFactory,
    clock: Clock = Clock.systemUTC(),
    networkClock: NetworkClock = NetworkClock()
) : ListRunner {
    private val network = ListFetcher(http, renderer, clock, networkClock)
    private val requests = ListRequests { network.now() }
    private val filler = ListFill(network, dates)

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
            result is ListResult.Page && result.items.isEmpty() && result.sitemap.isEmpty() ->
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
        val request = requests.history(recipe, sourceId, cursor, lane, listId, budget)
            ?: return ListResult.Failed(FailureKind.NO_ITEMS, detail = "history_missing")
        return page(request)
    }

    override suspend fun page(request: ListPageRequest): ListResult {
        val outcome = network.fetch(
            fetch = ListAnswerRules.mergeQuery(request.fetch, request.extraQuery),
            values = request.values,
            sourceId = request.sourceId,
            site = request.recipe.site,
            browser = request.recipe.browser,
            lane = request.lane,
            budget = request.budget,
            validators = request.validators,
            expected = ListAnswerRules.expected(request.parse),
            resource = FetchResource.LIST
        )
        return when (outcome) {
            is FetchOutcome.Failed -> ListResult.Failed(
                outcome.kind,
                outcome.retryAt,
                outcome.detail
            )

            FetchOutcome.NotModified -> ListResult.NotModified

            is FetchOutcome.Success -> read(request, outcome.answer)
        }
    }

    private suspend fun read(request: ListPageRequest, answer: FetchAnswer): ListResult {
        val recipe = request.recipe
        val answerDates = dates.datesFor(recipe, answer.answerNow)
        val parsed = try {
            ListParser.parse(request.parse, answer.text, answer.finalUrl, answerDates)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            return ListResult.Failed(FailureKind.WRONG_TYPE, detail = error.message)
        }
        val base = ListAnswerRules.baseUrl(request.parse, answer.finalUrl)
        if (parsed.sitemapIndex) {
            val segments = parsed.items.mapNotNull { story ->
                LinkRules.absolute(story.url, base, recipe.site)?.toString()
            }
            return ListResult.Page(
                items = emptyList(),
                next = null,
                end = null,
                validators = ListAnswerRules.validators(answer),
                answerNow = answer.answerNow,
                listId = request.listId,
                sitemap = segments
            )
        }
        val raw = request.limit?.let { limit -> parsed.items.take(limit) } ?: parsed.items
        val items = try {
            raw.mapNotNull { story ->
                currentCoroutineContext().ensureActive()
                ListItems.build(story, base, request)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            return ListResult.Failed(FailureKind.WRONG_TYPE, detail = error.message)
        }
        val kept = CardRules.dedupe(items)
        val filled = filler.fill(kept, request)
        return ListResult.Page(
            items = filled,
            next = null,
            end = null,
            validators = ListAnswerRules.validators(answer),
            answerNow = answer.answerNow,
            listId = request.listId,
            sitemap = emptyList()
        )
    }
}
