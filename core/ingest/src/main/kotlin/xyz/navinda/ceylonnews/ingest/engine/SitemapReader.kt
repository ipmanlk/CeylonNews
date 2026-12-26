package xyz.navinda.ceylonnews.ingest.engine

import java.time.Instant
import kotlinx.coroutines.CancellationException
import xyz.navinda.ceylonnews.ingest.engine.fetch.FetchOutcome
import xyz.navinda.ceylonnews.ingest.engine.list.ListPageReader
import xyz.navinda.ceylonnews.ingest.engine.list.ParsedList
import xyz.navinda.ceylonnews.ingest.engine.list.RawStory
import xyz.navinda.ceylonnews.ingest.engine.list.SitemapSegments
import xyz.navinda.ceylonnews.ingest.recipe.Pager
import xyz.navinda.ceylonnews.ingest.recipe.RecipeDefaults
import xyz.navinda.ceylonnews.ingest.timeline.Cursor
import xyz.navinda.ceylonnews.ingest.timeline.EndEvidence
import xyz.navinda.ceylonnews.ingest.timeline.EndReason

/** The next place a sitemap slice points at, or the answer that stopped it. */
internal sealed interface SitemapNext {
    data class Ready(val next: Cursor?, val remainder: SitemapRemainder) : SitemapNext

    data class Failed(val result: ListResult) : SitemapNext
}

/**
 * The unread part of one sitemap. An index is ordered newest first and its higher
 * numbers are probed before any listed child is read. Each answer's stories are parsed
 * once and then trimmed to the ones still unread, keeping one copy in memory.
 */
internal class SitemapReader(
    private val reader: ListPageReader,
    private val remainders: SitemapRemainderStore,
    private val now: () -> Instant
) {
    /** Opens a child that the cursor names, or chooses the next one when it names none. */
    suspend fun read(
        request: ListPageRequest,
        pager: Pager.Segments,
        address: String?,
        consumed: Int,
        state: SitemapRemainder,
        key: String,
        depth: Int
    ): ListResult {
        val current = when {
            state.segment == address -> state.copy(consumed = consumed)

            address == null -> state.copy(segment = null, stories = null, offset = 0, consumed = 0)

            else -> state.copy(
                segment = address,
                stories = null,
                offset = 0,
                consumed = consumed
            )
        }
        if (address == null) return choose(request, pager, current, key, depth)
        val stories = current.stories
        if (stories != null) return slice(request, pager, address, stories, current, key)
        return when (val outcome = reader.fetch(childSitemapRequest(request, address))) {
            is FetchOutcome.Failed -> AnswerResults.failed(outcome)

            FetchOutcome.NotModified -> ListResult.NotModified

            is FetchOutcome.Success -> {
                val answer = outcome.answer
                val parsed =
                    parseSitemap(reader, request, answer.text, answer.finalUrl, answer.answerNow)
                        ?: return AnswerResults.wrongType(SEGMENT_PARSE)
                open(
                    request,
                    pager,
                    address,
                    parsed,
                    answer.answerNow,
                    answer.finalUrl,
                    current,
                    key,
                    depth
                )
            }
        }
    }

    /** Reads an answer the caller already parsed, without downloading it again. */
    suspend fun open(
        request: ListPageRequest,
        pager: Pager.Segments,
        address: String,
        parsed: ParsedList,
        answerNow: Instant,
        finalUrl: String,
        state: SitemapRemainder,
        key: String,
        depth: Int
    ): ListResult {
        if (parsed.sitemapIndex) {
            if (depth > NESTED_SEGMENT_DEPTH) return AnswerResults.wrongType(NESTED_INDEX)
            val ordered = planSitemap(reader, request, pager, parsed, finalUrl)
                ?: return AnswerResults.wrongType(SITEMAP_ORDER)
            if (ordered.addresses.isEmpty()) {
                return AnswerResults.endPage(
                    request,
                    answerNow,
                    EndReason.SEGMENTS_ENDED,
                    EMPTY_INDEX
                )
            }
            val base = ordered.addresses.firstOrNull().takeIf { ordered.numbered }
            val start = if (ordered.numbered) {
                SitemapSegments.probeStart(
                    ordered.addresses
                )
            } else {
                null
            }
            val nested = state.copy(
                answerNow = answerNow,
                storedAt = now(),
                segments = ordered.addresses + state.segments,
                segment = null,
                stories = null,
                offset = 0,
                consumed = 0,
                finalUrl = "",
                probeBase = base,
                probeStart = start,
                probeFrom = start,
                probeStep = 1
            )
            remainders.write(key, nested)
            return choose(request, pager, nested, key, depth + 1)
        }
        val stories = sortSitemapStories(parsed.items)
        val current = state.copy(
            answerNow = answerNow,
            storedAt = now(),
            segment = address,
            stories = stories,
            offset = 0,
            finalUrl = finalUrl,
            consumed = state.consumed.coerceIn(0, stories.size)
        )
        remainders.write(key, current)
        return slice(request, pager, address, stories, current, key)
    }

    /** Probing runs before any listed child, then the children follow newest first. */
    private suspend fun choose(
        request: ListPageRequest,
        pager: Pager.Segments,
        state: SitemapRemainder,
        key: String,
        depth: Int
    ): ListResult {
        var current = state
        if (current.probeBase != null && current.probeStart != null) {
            when (val step = probe(request, pager, current)) {
                is SitemapNext.Failed -> return step.result

                is SitemapNext.Ready -> {
                    val segment = step.remainder.segment
                    if (step.next != null && segment != null) {
                        remainders.write(key, step.remainder)
                        return read(request, pager, segment, 0, step.remainder, key, depth)
                    }
                    current = cleared(current)
                }
            }
        }
        val next = current.segments.firstOrNull() ?: return emptyRemainder(request, current)
        val opening = current.copy(
            segment = next,
            segments = current.segments.drop(1),
            stories = null,
            offset = 0,
            consumed = 0
        )
        return read(request, pager, next, 0, opening, key, depth)
    }

    private suspend fun slice(
        request: ListPageRequest,
        pager: Pager.Segments,
        address: String,
        stories: List<RawStory>,
        state: SitemapRemainder,
        key: String
    ): ListResult {
        val total = state.offset + stories.size
        val from = state.consumed.coerceIn(state.offset, total)
        val chosen = stories.drop(from - state.offset).take(RecipeDefaults.LISTING_LIMIT)
        val items = try {
            reader.finish(chosen, request, state.finalUrl)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            return AnswerResults.wrongType(error.message)
        }
        val done = from + chosen.size
        val unfilled = items.indexOfFirst { it.rejected == null && !it.filled }
        val nextConsumed = if (unfilled >= 0) from + unfilled else done
        val current = state.copy(
            storedAt = now(),
            stories = stories.drop(nextConsumed - state.offset),
            offset = nextConsumed,
            consumed = nextConsumed
        )
        return when (val step = nextStep(request, pager, address, current, total)) {
            is SitemapNext.Failed -> {
                if (items.isEmpty()) {
                    step.result
                } else {
                    remainders.write(key, current)
                    page(request, items, null, null, current.answerNow)
                }
            }

            is SitemapNext.Ready -> {
                remainders.write(key, step.remainder)
                page(
                    request,
                    items,
                    step.next,
                    if (items.isEmpty() && step.next == null) {
                        AnswerResults.evidence(
                            current.answerNow,
                            EndReason.SEGMENTS_ENDED,
                            STORED_REMAINDER
                        )
                    } else {
                        null
                    },
                    current.answerNow
                )
            }
        }
    }

    private suspend fun nextStep(
        request: ListPageRequest,
        pager: Pager.Segments,
        address: String,
        current: SitemapRemainder,
        total: Int
    ): SitemapNext {
        if (current.offset < total) {
            return SitemapNext.Ready(Cursor.Segments(address, current.offset), current)
        }
        if (current.probeBase != null && current.probeStart != null) {
            when (val step = probe(request, pager, current)) {
                is SitemapNext.Failed -> return step
                is SitemapNext.Ready -> if (step.next != null) return step
            }
        }
        return listed(current)
    }

    /** The next listed child, or no next place when the index and its files are done. */
    private fun listed(state: SitemapRemainder): SitemapNext {
        val next = state.segments.firstOrNull()
            ?: return SitemapNext.Ready(null, state)
        return SitemapNext.Ready(
            Cursor.Segments(next, 0),
            state.copy(
                segment = next,
                segments = state.segments.drop(1),
                stories = null,
                offset = 0,
                consumed = 0,
                finalUrl = ""
            )
        )
    }

    /**
     * An index can lag behind its files. The next numbers above its highest child are
     * tried with growing gaps, never past the pager's span. A missing number is a miss;
     * any other failure is a real failure and not an end.
     */
    private suspend fun probe(
        request: ListPageRequest,
        pager: Pager.Segments,
        state: SitemapRemainder
    ): SitemapNext {
        val base = state.probeBase ?: return SitemapNext.Ready(null, cleared(state))
        val start = state.probeStart ?: return SitemapNext.Ready(null, cleared(state))
        var from = state.probeFrom ?: start
        var step = state.probeStep.coerceIn(1, PROBE_MAX_STEP)
        while (SitemapSegments.withinSpan(start, from)) {
            val address = SitemapSegments.withNumber(base, from)
                ?: return SitemapNext.Ready(null, cleared(state))
            when (val outcome = reader.fetch(childSitemapRequest(request, address))) {
                is FetchOutcome.Failed -> {
                    if (outcome.status != 404) {
                        return SitemapNext.Failed(AnswerResults.failed(outcome))
                    }
                    from += step
                    step = (step * 2).coerceAtMost(PROBE_MAX_STEP)
                }

                FetchOutcome.NotModified -> return SitemapNext.Failed(ListResult.NotModified)

                is FetchOutcome.Success -> {
                    val answer = outcome.answer
                    val parsed =
                        parseSitemap(
                            reader,
                            request,
                            answer.text,
                            answer.finalUrl,
                            answer.answerNow
                        )
                            ?: return SitemapNext.Failed(AnswerResults.wrongType(SEGMENT_PARSE))
                    val nested = parsed.sitemapIndex
                    return SitemapNext.Ready(
                        Cursor.Segments(address, 0),
                        state.copy(
                            answerNow = answer.answerNow,
                            storedAt = now(),
                            segment = address,
                            stories = if (nested) null else sortSitemapStories(parsed.items),
                            offset = 0,
                            consumed = 0,
                            finalUrl = if (nested) "" else answer.finalUrl,
                            probeBase = if (nested) null else base,
                            probeStart = if (nested) null else start,
                            probeFrom = if (nested) null else from + 1,
                            probeStep = 1
                        )
                    )
                }
            }
        }
        return SitemapNext.Ready(null, cleared(state))
    }

    private fun cleared(state: SitemapRemainder): SitemapRemainder =
        state.copy(probeBase = null, probeStart = null, probeFrom = null, probeStep = 1)

    private fun emptyRemainder(
        request: ListPageRequest,
        state: SitemapRemainder
    ): ListResult = AnswerResults.endPage(
        request,
        state.answerNow,
        EndReason.SEGMENTS_ENDED,
        STORED_REMAINDER
    )

    private fun page(
        request: ListPageRequest,
        items: List<Item>,
        next: Cursor?,
        end: EndEvidence?,
        answerNow: Instant
    ): ListResult.Page =
        ListResult.Page(
            items = items,
            next = next,
            end = end,
            validators = null,
            answerNow = answerNow,
            listId = request.listId
        )

    private companion object {
        const val EMPTY_INDEX = "empty_sitemap_index"
        const val STORED_REMAINDER = "stored_remainder"
        const val SEGMENT_PARSE = "segment_parse"
        const val SITEMAP_ORDER = "sitemap_order"
        const val NESTED_INDEX = "nested_sitemap_index"
        const val NESTED_SEGMENT_DEPTH = 1
        const val PROBE_MAX_STEP = 32
    }
}
