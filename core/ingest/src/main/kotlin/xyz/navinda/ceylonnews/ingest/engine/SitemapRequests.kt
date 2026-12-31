package xyz.navinda.ceylonnews.ingest.engine

import java.time.Instant
import kotlinx.coroutines.CancellationException
import xyz.navinda.ceylonnews.ingest.engine.list.ListPageReader
import xyz.navinda.ceylonnews.ingest.engine.list.OrderedSegments
import xyz.navinda.ceylonnews.ingest.engine.list.ParsedList
import xyz.navinda.ceylonnews.ingest.engine.list.RawStory
import xyz.navinda.ceylonnews.ingest.engine.list.SitemapSegments
import xyz.navinda.ceylonnews.ingest.recipe.HttpMethod
import xyz.navinda.ceylonnews.ingest.recipe.Pager

/** A child sitemap is read with the same rules but without the index's own values. */
internal fun childSitemapRequest(
    request: ListPageRequest,
    address: String
): ListPageRequest = request.copy(
    fetch = request.fetch.copy(
        url = address,
        method = HttpMethod.GET,
        query = null,
        body = null,
        prepare = null
    ),
    values = emptyMap(),
    extraQuery = emptyMap(),
    nextTake = null
)

internal fun planSitemap(
    reader: ListPageReader,
    request: ListPageRequest,
    pager: Pager.Segments,
    parsed: ParsedList,
    finalUrl: String
): OrderedSegments? = SitemapSegments.order(
    SitemapSegments.matched(
        reader.sitemapEntries(request, finalUrl, parsed),
        pager.match
    )
)

internal fun parseSitemap(
    reader: ListPageReader,
    request: ListPageRequest,
    text: String,
    finalUrl: String,
    answerNow: Instant
): ParsedList? = try {
    reader.parseStored(request, text, finalUrl, answerNow)
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (error: Exception) {
    null
}

internal fun sortSitemapStories(stories: List<RawStory>): List<RawStory> =
    stories.sortedWith(compareByDescending<RawStory> { story -> story.time?.at })
