package xyz.navinda.ceylonnews.ingest.engine.list

import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import xyz.navinda.ceylonnews.ingest.engine.FailureKind
import xyz.navinda.ceylonnews.ingest.engine.FillLookup
import xyz.navinda.ceylonnews.ingest.engine.Item
import xyz.navinda.ceylonnews.ingest.engine.ListDateFactory
import xyz.navinda.ceylonnews.ingest.engine.ListPageRequest
import xyz.navinda.ceylonnews.ingest.engine.ListResult
import xyz.navinda.ceylonnews.ingest.engine.extract.ExtractorReader
import xyz.navinda.ceylonnews.ingest.engine.fetch.FetchAnswer
import xyz.navinda.ceylonnews.ingest.engine.fetch.FetchOutcome
import xyz.navinda.ceylonnews.ingest.engine.fetch.ListFetcher
import xyz.navinda.ceylonnews.ingest.net.FetchResource
import xyz.navinda.ceylonnews.ingest.timeline.Cursor

/**
 * One list answer, fetched once and turned into finished items. The steps are exposed
 * separately so a sitemap walker can pick the cards it needs before they are finished.
 */
internal class ListPageReader(
    private val network: ListFetcher,
    private val dates: ListDateFactory,
    lookup: FillLookup = FillLookup.NONE
) {
    private val filler = ListFill(network, dates, lookup)

    /** The answer of one request, before it is read. */
    suspend fun fetch(request: ListPageRequest): FetchOutcome =
        network.fetch(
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

    /** One request, parsed and finished into items. */
    suspend fun read(request: ListPageRequest): ListResult =
        when (val outcome = fetch(request)) {
            is FetchOutcome.Failed -> ListResult.Failed(
                outcome.kind,
                outcome.retryAt,
                outcome.detail,
                outcome.status,
                outcome.bodyText
            )

            FetchOutcome.NotModified -> ListResult.NotModified

            is FetchOutcome.Success -> readAnswer(request, outcome.answer)
        }

    /** The cards of one answer, read once and kept in the order the publisher wrote them. */
    fun parse(request: ListPageRequest, answer: FetchAnswer): ParsedList =
        ListParser.parse(
            request.parse,
            answer.text,
            answer.finalUrl,
            dates.datesFor(request.recipe, answer.answerNow)
        )

    /** The cards of an answer that was already downloaded, read against its own time. */
    fun parseStored(
        request: ListPageRequest,
        text: String,
        finalUrl: String,
        answerNow: Instant
    ): ParsedList =
        ListParser.parse(request.parse, text, finalUrl, dates.datesFor(request.recipe, answerNow))

    /** The child sitemap addresses of an index answer, with the index's own lastmod. */
    fun sitemapEntries(
        request: ListPageRequest,
        finalUrl: String,
        parsed: ParsedList
    ): List<SitemapEntry> {
        val base = ListAnswerRules.baseUrl(request.parse, finalUrl)
        return parsed.items.mapNotNull { story ->
            val address = LinkRules.absolute(story.url, base, request.recipe.site)
                ?.toString() ?: return@mapNotNull null
            SitemapEntry(address, story.time?.at)
        }
    }

    /** The child sitemap addresses of an index answer. */
    fun sitemaps(request: ListPageRequest, finalUrl: String, parsed: ParsedList): List<String> =
        sitemapEntries(request, finalUrl, parsed).map { it.address }

    /** Turns the chosen cards into items, with their checks, duplicates and fill. */
    suspend fun finish(
        raw: List<RawStory>,
        request: ListPageRequest,
        finalUrl: String
    ): List<Item> = finishMapped(raw, request, finalUrl).map { it.second }

    /** Turns cards into items while keeping each retained item linked to its source story. */
    suspend fun finishMapped(
        raw: List<RawStory>,
        request: ListPageRequest,
        finalUrl: String
    ): List<Pair<RawStory, Item>> {
        val base = ListAnswerRules.baseUrl(request.parse, finalUrl)
        val entries = raw.map { story ->
            currentCoroutineContext().ensureActive()
            story to ListItems.build(story, base, request)
        }
        val kept = CardRules.dedupeMapped(entries) { it.second }
        val filled = filler.fill(kept.map { it.second }, request)
        return kept.zip(filled) { entry, item -> entry.first to item }
    }

    private suspend fun readAnswer(request: ListPageRequest, answer: FetchAnswer): ListResult {
        val parsed = try {
            parse(request, answer)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            return ListResult.Failed(FailureKind.WRONG_TYPE, detail = error.message)
        }
        if (parsed.sitemapIndex) {
            return ListResult.Page(
                items = emptyList(),
                next = null,
                end = null,
                validators = ListAnswerRules.validators(answer),
                answerNow = answer.answerNow,
                listId = request.listId,
                sitemap = sitemaps(request, answer.finalUrl, parsed)
            )
        }
        val raw = request.limit?.let { limit -> parsed.items.take(limit) } ?: parsed.items
        val items = try {
            finish(raw, request, answer.finalUrl)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            return ListResult.Failed(FailureKind.WRONG_TYPE, detail = error.message)
        }
        return ListResult.Page(
            items = items,
            next = nextToken(request, answer),
            end = null,
            validators = ListAnswerRules.validators(answer),
            answerNow = answer.answerNow,
            listId = request.listId,
            sitemap = emptyList(),
            singleTime = ListAnswerRules.singleTime(items.map { it.time }),
            answerItems = parsed.items.size
        )
    }

    /** The following address a `next` pager reads, or null when the answer holds none. */
    private fun nextToken(request: ListPageRequest, answer: FetchAnswer): Cursor? {
        val take = request.nextTake ?: return null
        val token = ExtractorReader.read(take, ListAnswerRules.source(answer.text, answer.finalUrl))
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: return null
        val resolved = resolve(token, answer.finalUrl, request) ?: token
        return Cursor.Next(resolved, answer.answerNow)
    }

    /** A path-like token becomes an address of the answer that carried it. */
    private fun resolve(token: String, finalUrl: String, request: ListPageRequest): String? {
        if (!token.startsWith("/") && !token.startsWith("./") && !token.startsWith("../")) {
            return null
        }
        val base = finalUrl.toHttpUrlOrNull() ?: return null
        return LinkRules.absolute(token, base, request.recipe.site)?.toString()
    }
}
