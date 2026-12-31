package xyz.navinda.ceylonnews.ingest.engine

import java.time.Duration
import java.time.Instant
import xyz.navinda.ceylonnews.ingest.engine.fetch.FetchAnswer
import xyz.navinda.ceylonnews.ingest.engine.fetch.FetchOutcome
import xyz.navinda.ceylonnews.ingest.engine.list.ListPageReader
import xyz.navinda.ceylonnews.ingest.engine.list.RawStory
import xyz.navinda.ceylonnews.ingest.engine.list.SitemapSegments

/** A probed child sitemap's stories, kept so reading it does not download it again. */
internal class SitemapParsedSegment(
    val stories: List<RawStory>,
    val finalUrl: String,
    val answerNow: Instant
)

/** How long a parsed child may be reused before its file is downloaded again. */
internal val SITEMAP_CACHE_TTL: Duration = Duration.ofMinutes(10)

/**
 * The parsed children probing found, capped and keyed by pipeline and list. An entry
 * is used once and only for a short time, because a growing sitemap file must be read
 * again rather than answered from an old copy.
 */
internal class SitemapSegmentCache {
    private data class Entry(val value: SitemapParsedSegment, val downloadedAt: Instant)

    private val lock = Any()
    private val entries = object : LinkedHashMap<String, Entry>() {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, Entry>?
        ): Boolean = size > MAX_ENTRIES
    }

    fun put(key: String, value: SitemapParsedSegment, downloadedAt: Instant) =
        synchronized(lock) {
            entries[key] = Entry(value, downloadedAt)
        }

    fun take(key: String, at: Instant): SitemapParsedSegment? = synchronized(lock) {
        val entry = entries.remove(key) ?: return null
        entry.value.takeIf { !at.isAfter(entry.downloadedAt.plus(SITEMAP_CACHE_TTL)) }
    }

    private companion object {
        const val MAX_ENTRIES = 8
    }
}

internal fun sitemapCacheKey(key: String, address: String): String = "$key\n$address"

/**
 * Scans the numbers above an index's highest child before any of them is read. Numbers
 * skipped by a jump are checked once a higher file is found, then the found files are
 * handed back highest first so a newer story is never read after an older one.
 */
internal suspend fun probeHigher(
    reader: ListPageReader,
    request: ListPageRequest,
    state: SitemapRemainder,
    cache: SitemapSegmentCache,
    key: String,
    now: () -> Instant
): SitemapNext {
    val base = state.probeBase ?: return SitemapNext.Ready(null, clearedProbe(state))
    val start = state.probeStart ?: return SitemapNext.Ready(null, clearedProbe(state))
    var from = state.probeFrom ?: start
    var step = state.probeStep.coerceIn(1, PROBE_MAX_STEP)
    val hits = mutableListOf<Pair<Int, String>>()
    val skipped = mutableListOf<Int>()

    while (SitemapSegments.withinSpan(start, from)) {
        val address = SitemapSegments.withNumber(base, from) ?: break
        when (val outcome = reader.fetch(childSitemapRequest(request, address))) {
            is FetchOutcome.Failed -> {
                if (outcome.status == 404) {
                    if (step > 1) skipped += (from + 1 until from + step)
                    from += step
                    step = (step * 2).coerceAtMost(PROBE_MAX_STEP)
                } else if (outcome.detail != RUN_BUDGET || hits.isEmpty()) {
                    return SitemapNext.Failed(AnswerResults.failed(outcome))
                } else {
                    return found(state, hits)
                }
            }

            FetchOutcome.NotModified -> return SitemapNext.Failed(ListResult.NotModified)

            is FetchOutcome.Success -> {
                register(
                    reader,
                    request,
                    outcome.answer,
                    from,
                    address,
                    hits,
                    cache,
                    key,
                    now
                )
                    ?: return SitemapNext.Failed(AnswerResults.wrongType(SEGMENT_PARSE))
                for (number in skipped) {
                    if (!SitemapSegments.withinSpan(start, number)) continue
                    val gap = SitemapSegments.withNumber(base, number) ?: continue
                    when (val gapOutcome = reader.fetch(childSitemapRequest(request, gap))) {
                        is FetchOutcome.Failed -> {
                            if (gapOutcome.status == 404) continue
                            if (gapOutcome.detail != RUN_BUDGET || hits.isEmpty()) {
                                return SitemapNext.Failed(AnswerResults.failed(gapOutcome))
                            }
                            return found(state, hits)
                        }

                        FetchOutcome.NotModified ->
                            return SitemapNext.Failed(ListResult.NotModified)

                        is FetchOutcome.Success ->
                            register(
                                reader,
                                request,
                                gapOutcome.answer,
                                number,
                                gap,
                                hits,
                                cache,
                                key,
                                now
                            ) ?: return SitemapNext.Failed(
                                AnswerResults.wrongType(SEGMENT_PARSE)
                            )
                    }
                }
                skipped.clear()
                from += 1
                step = 1
            }
        }
    }
    return found(state, hits)
}

private suspend fun register(
    reader: ListPageReader,
    request: ListPageRequest,
    answer: FetchAnswer,
    number: Int,
    address: String,
    hits: MutableList<Pair<Int, String>>,
    cache: SitemapSegmentCache,
    key: String,
    now: () -> Instant
): Unit? {
    val parsed = parseSitemap(reader, request, answer.text, answer.finalUrl, answer.answerNow)
        ?: return null
    if (!parsed.sitemapIndex) {
        cache.put(
            sitemapCacheKey(key, address),
            SitemapParsedSegment(
                stories = sortSitemapStories(parsed.items),
                finalUrl = answer.finalUrl,
                answerNow = answer.answerNow
            ),
            now()
        )
    }
    hits += number to address
    return Unit
}

private fun found(
    state: SitemapRemainder,
    hits: List<Pair<Int, String>>
): SitemapNext {
    val ordered = hits.sortedByDescending { it.first }.map { it.second }
    val remainder = state.copy(
        segments = ordered + state.segments,
        segment = null,
        stories = null,
        offset = 0,
        consumed = 0,
        probeBase = null,
        probeStart = null,
        probeFrom = null,
        probeStep = 1
    )
    return SitemapNext.Ready(null, remainder)
}

private fun clearedProbe(state: SitemapRemainder): SitemapRemainder = state.copy(
    probeBase = null,
    probeStart = null,
    probeFrom = null,
    probeStep = 1
)

private const val PROBE_MAX_STEP = 32
private const val RUN_BUDGET = "run_request_budget"
private const val SEGMENT_PARSE = "segment_parse"
