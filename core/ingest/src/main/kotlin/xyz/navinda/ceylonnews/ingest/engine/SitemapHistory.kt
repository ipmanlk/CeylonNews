package xyz.navinda.ceylonnews.ingest.engine

import java.time.Instant
import kotlinx.coroutines.CancellationException
import xyz.navinda.ceylonnews.ingest.engine.fetch.FetchOutcome
import xyz.navinda.ceylonnews.ingest.engine.list.ListPageReader
import xyz.navinda.ceylonnews.ingest.engine.list.ParsedList
import xyz.navinda.ceylonnews.ingest.recipe.Pager
import xyz.navinda.ceylonnews.ingest.timeline.Cursor

/**
 * Opens one sitemap answer and hands its unread part to [SitemapReader]. The reader
 * orders an index's children newest first, probes above its highest number before it
 * reads any child, and keeps only the stories that are still unread.
 */
internal class SitemapHistory(
    private val reader: ListPageReader,
    private val remainders: SitemapRemainderStore,
    private val now: () -> Instant
) {
    private val segments = SitemapReader(reader, remainders, now)

    suspend fun run(
        request: ListPageRequest,
        pager: Pager.Segments,
        cursor: Cursor?
    ): ListResult {
        val key = remainderKey(request)
        val stored = remainders.read(key, now())
        val segmentsCursor = cursor as? Cursor.Segments
        val segment = segmentsCursor?.segment
        if (segmentsCursor != null && segment != null) {
            return segments.read(
                request,
                pager,
                segment,
                segmentsCursor.consumed,
                resume(stored, segment),
                key,
                0
            )
        }
        return start(request, pager, key)
    }

    private suspend fun start(
        request: ListPageRequest,
        pager: Pager.Segments,
        key: String
    ): ListResult = when (val outcome = reader.fetch(request)) {
        is FetchOutcome.Failed ->
            AnswerResults.wordpressEnd(request, AnswerResults.failed(outcome), now())

        FetchOutcome.NotModified -> ListResult.NotModified

        is FetchOutcome.Success -> {
            val answer = outcome.answer
            val parsed = parse(request, answer.text, answer.finalUrl, answer.answerNow)
            if (parsed == null) {
                AnswerResults.wrongType(SEGMENT_PARSE)
            } else {
                segments.open(
                    request,
                    pager,
                    answer.finalUrl,
                    parsed,
                    answer.answerNow,
                    answer.finalUrl,
                    SitemapRemainder(answerNow = answer.answerNow, storedAt = now()),
                    key,
                    0
                )
            }
        }
    }

    /** A stored remainder for the same segment is reused; a stale place starts clean. */
    private fun resume(stored: SitemapRemainder?, segment: String): SitemapRemainder {
        if (stored == null) {
            return SitemapRemainder(answerNow = now(), storedAt = now(), segment = segment)
        }
        if (stored.segment == segment) return stored
        return stored.copy(
            storedAt = now(),
            segments = after(stored.segments, segment),
            segment = segment,
            stories = null,
            offset = 0,
            consumed = 0,
            probeBase = null,
            probeStart = null,
            probeFrom = null,
            probeStep = 1
        )
    }

    /** The listed children left after one address. */
    private fun after(segments: List<String>, address: String): List<String> {
        val index = segments.indexOf(address)
        return if (index < 0) segments else segments.drop(index + 1)
    }

    private fun remainderKey(request: ListPageRequest): String =
        "${request.sourceId}::${request.listId}"

    private fun parse(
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

    private companion object {
        const val SEGMENT_PARSE = "segment_parse"
    }
}
