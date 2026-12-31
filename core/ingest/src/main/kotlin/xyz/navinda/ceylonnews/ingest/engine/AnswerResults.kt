package xyz.navinda.ceylonnews.ingest.engine

import java.time.Instant
import xyz.navinda.ceylonnews.ingest.engine.fetch.FetchOutcome
import xyz.navinda.ceylonnews.ingest.timeline.EndEvidence
import xyz.navinda.ceylonnews.ingest.timeline.EndReason

/**
 * The results every list answer builds the same way: a failed fetch as a failure, an
 * unusable answer as a wrong type, an answer with no entries as an end, and an empty
 * end page that names the request's list.
 */
internal object AnswerResults {
    fun failed(outcome: FetchOutcome.Failed): ListResult.Failed =
        ListResult.Failed(
            outcome.kind,
            outcome.retryAt,
            outcome.detail,
            outcome.status,
            outcome.bodyText
        )

    fun wrongType(detail: String?): ListResult.Failed =
        ListResult.Failed(FailureKind.WRONG_TYPE, detail = detail)

    fun endPage(
        request: ListPageRequest,
        at: Instant,
        reason: EndReason,
        detail: String? = null
    ): ListResult.Page =
        ListResult.Page(
            items = emptyList(),
            next = null,
            end = evidence(at, reason, detail),
            validators = null,
            answerNow = at,
            listId = request.listId
        )

    fun evidence(at: Instant, reason: EndReason, detail: String? = null): EndEvidence =
        EndEvidence(reason, at, detail)

    /**
     * A WordPress page past its last one answers `400` with a specific code. That is the
     * pager saying the list has no more pages, not a network or recipe problem.
     */
    fun wordpressEnd(
        request: ListPageRequest,
        result: ListResult.Failed,
        at: Instant
    ): ListResult {
        val body = result.bodyText ?: return result
        if (result.status != 400 || !body.contains(WP_INVALID_PAGE)) return result
        return endPage(request, at, EndReason.EMPTY_PAGE, WP_INVALID_PAGE)
    }

    private const val WP_INVALID_PAGE = "rest_post_invalid_page_number"
}
