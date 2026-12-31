package xyz.navinda.ceylonnews.ingest.engine

import java.time.Instant
import java.time.LocalDate
import xyz.navinda.ceylonnews.ingest.engine.fetch.Placeholders
import xyz.navinda.ceylonnews.ingest.engine.list.ListPageReader
import xyz.navinda.ceylonnews.ingest.recipe.DateStep
import xyz.navinda.ceylonnews.ingest.recipe.Pager
import xyz.navinda.ceylonnews.ingest.recipe.ParseAs
import xyz.navinda.ceylonnews.ingest.timeline.Cursor
import xyz.navinda.ceylonnews.ingest.timeline.EndEvidence
import xyz.navinda.ceylonnews.ingest.timeline.EndReason

/**
 * One older page of one named list. The runner reports what the answer says: its
 * items, where the next page starts and any end the answer itself proves. Whether a
 * page is trustworthy, and what it proves about coverage, is the walker's decision.
 */
internal class HistoryRunner(
    private val reader: ListPageReader,
    private val remainders: SitemapRemainderStore,
    private val now: () -> Instant
) {
    private val sitemaps = SitemapHistory(reader, remainders, now)

    suspend fun run(request: ListPageRequest, pager: Pager, cursor: Cursor?): ListResult =
        if (pager is Pager.Segments) {
            sitemaps.run(request, pager, cursor)
        } else {
            page(request, pager, cursor)
        }

    private suspend fun page(
        request: ListPageRequest,
        pager: Pager,
        cursor: Cursor?
    ): ListResult = when (val result = reader.read(request)) {
        is ListResult.NotModified -> result

        is ListResult.Missing -> result

        is ListResult.Failed -> if (pager is Pager.Date && result.status in DATE_MISSING_STATUSES) {
            ListResult.Missing(result.status, result.detail)
        } else {
            AnswerResults.wordpressEnd(request, result, now())
        }

        is ListResult.Page -> pageResult(request, pager, cursor, result)
    }

    private fun pageResult(
        request: ListPageRequest,
        pager: Pager,
        cursor: Cursor?,
        result: ListResult.Page
    ): ListResult {
        if (emptyJsonEnd(request, pager, result)) {
            return result.copy(
                items = emptyList(),
                next = null,
                end = AnswerResults.evidence(result.answerNow, EndReason.EMPTY_PAGE, EMPTY_JSON)
            )
        }
        return result.copy(
            next = nextCursor(request, pager, cursor, result),
            end = nextEnd(pager, cursor, result),
            singleTime = singleTime(pager, result)
        )
    }

    /**
     * An explicit empty JSON answer ends a paged list. Only the answer itself can prove
     * that: a page whose entries were all rejected by a link rule still listed stories,
     * so it never ends the list. An embedded answer, an empty day and an empty sitemap
     * are not ends.
     */
    private fun emptyJsonEnd(
        request: ListPageRequest,
        pager: Pager,
        result: ListResult.Page
    ): Boolean =
        result.answerItems == 0 &&
            pager !is Pager.Date &&
            pager !is Pager.Segments &&
            request.parse.kind == ParseAs.JSON &&
            request.parse.embedded == null

    private fun nextCursor(
        request: ListPageRequest,
        pager: Pager,
        cursor: Cursor?,
        page: ListResult.Page
    ): Cursor? = when (pager) {
        is Pager.None -> null

        is Pager.Time -> oldest(page.items)?.let { Cursor.Time(before = it) }

        is Pager.Page -> {
            val used = (cursor as? Cursor.Page)?.page ?: pager.first
            Cursor.Page(used + 1, marks(page.items), page.answerNow)
        }

        is Pager.Offset -> {
            val used = (cursor as? Cursor.Offset)?.offset ?: pager.first
            Cursor.Offset(used + pager.step, marks(page.items), page.answerNow)
        }

        is Pager.Next -> page.next?.takeIf { next ->
            !(next as? Cursor.Next)?.token.isNullOrBlank()
        }

        is Pager.Date -> {
            val day = requestedDay(request) ?: return null
            Cursor.Date(day.minusDays(if (pager.step == DateStep.WEEK) 7L else 1L))
        }

        is Pager.Segments -> page.next
    }

    /** No token on a next answer, or the same token again, is what that pager proves. */
    private fun nextEnd(
        pager: Pager,
        cursor: Cursor?,
        page: ListResult.Page
    ): EndEvidence? {
        if (pager !is Pager.Next) return null
        val token = (page.next as? Cursor.Next)?.token
        return when {
            token.isNullOrBlank() ->
                AnswerResults.evidence(page.answerNow, EndReason.NEXT_ENDED, NO_NEXT)

            cursor is Cursor.Next && cursor.token == token ->
                AnswerResults.evidence(page.answerNow, EndReason.EMPTY_PAGE, REPEATED_PAGE)

            else -> null
        }
    }

    /**
     * One second shared by every story is a fact only when the pager cannot page
     * through that second itself.
     */
    private fun singleTime(pager: Pager, page: ListResult.Page): Instant? =
        (pager as? Pager.Time)?.takeIf { it.ties == null }?.let { page.singleTime }

    private fun requestedDay(request: ListPageRequest): LocalDate? =
        Placeholders.requestedDate(request.values)

    /** The story ids a later place may use to recognise this page again. */
    private fun marks(items: List<Item>): List<String> = items.mapNotNull { item ->
        val key = item.keys.firstOrNull { it.kind == ArticleKeyKind.URL }
            ?: item.keys.firstOrNull()
        key?.value
    }.distinct()

    private fun oldest(items: List<Item>): Instant? =
        items.mapNotNull { it.time?.at }.minOrNull()

    private companion object {
        const val EMPTY_JSON = "empty_json"
        const val NO_NEXT = "no_next"
        const val REPEATED_PAGE = "repeated_page"
    }
}
