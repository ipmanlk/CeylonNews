package xyz.navinda.ceylonnews.ingest.engine.time

import java.time.Instant
import java.time.temporal.ChronoUnit
import xyz.navinda.ceylonnews.ingest.engine.ParsedTime
import xyz.navinda.ceylonnews.ingest.engine.TimePrecision
import xyz.navinda.ceylonnews.ingest.engine.TimeSource

/** Whether a story was first seen in a newest list or in an older-story list. */
enum class StoryOrigin {
    LATEST,
    HISTORY
}

/** The trust and display state of a story's chosen date. */
enum class TimeStatus {
    EXACT,
    UPDATED,
    DATE_ONLY,
    SCHEDULED,
    LOW_CONFIDENCE,
    MISSING,
    SKIPPED
}

/**
 * The date chosen for one story after scoring and plausibility. [publishedAt] is the
 * chosen instant, including a scheduled or skipped future date; only [hasDate] and
 * [coverageAt] decide whether the story can be stored and prove coverage.
 */
data class ResolvedTime(
    val publishedAt: Instant?,
    val updatedAt: Instant?,
    val precision: TimePrecision,
    val confidence: Int,
    val source: TimeSource?,
    val status: TimeStatus,
    val raw: String?,
    val zone: String?,
    val skipped: Boolean = false
) {
    val hasDate: Boolean
        get() = publishedAt != null && !skipped &&
            status != TimeStatus.MISSING && status != TimeStatus.SKIPPED

    /** A skipped future story proves nothing about the page beyond it. */
    val coverageAt: Instant? get() = if (hasDate) publishedAt else null

    val trusted: Boolean
        get() = status == TimeStatus.EXACT || status == TimeStatus.UPDATED ||
            status == TimeStatus.DATE_ONLY
}

/**
 * Chooses one date from a story's candidate dates using confidence, precision and
 * source, then applies the plausibility rules. A feed or list date that repeats the
 * same second on three or more stories is treated as generated and loses confidence.
 */
object DateResolver {
    private val EARLIEST = Instant.parse("2000-01-01T00:00:00Z")
    private val MEDIUM_CONFIDENCE = 2
    private val LOW_CONFIDENCE = 1

    fun resolve(candidates: List<ParsedTime>, now: Instant): ResolvedTime =
        resolveBatch(listOf(candidates), now).single()

    fun resolveBatch(stories: List<List<ParsedTime>>, now: Instant): List<ResolvedTime> {
        val adjusted = penalizeGeneratedFeedDates(stories)
        return adjusted.map { candidates -> resolveOne(candidates, now) }
    }

    fun score(time: ParsedTime): Int = trustScore(time.confidence, time.precision, time.source)

    fun trustScore(confidence: Int, precision: TimePrecision, source: TimeSource?): Int =
        confidence * 100 + precisionRank(precision) * 10 + sourceRank(source)

    fun trustScore(time: ResolvedTime): Int {
        if (!time.hasDate) return 0
        return trustScore(time.confidence, time.precision, time.source)
    }

    private fun resolveOne(candidates: List<ParsedTime>, now: Instant): ResolvedTime {
        val notAncient = candidates.filter { !it.at.isBefore(EARLIEST) }
        val latestAllowed = now.plus(24, ChronoUnit.HOURS)
        val future = notAncient.filter { it.at.isAfter(latestAllowed) }
        val nearFutureEdge = now.plus(1, ChronoUnit.HOURS)
        val usable = notAncient
            .filter { !it.at.isAfter(latestAllowed) }
            .map { candidate ->
                if (candidate.at.isAfter(nearFutureEdge)) {
                    candidate.copy(confidence = minOf(candidate.confidence, LOW_CONFIDENCE))
                } else {
                    candidate
                }
            }

        val published = usable
            .filter { it.source != TimeSource.UPDATED }
            .maxByOrNull(::score)
        val updated = usable
            .filter { it.source == TimeSource.UPDATED }
            .maxByOrNull(::score)
        val chosen = published ?: updated

        if (chosen == null) {
            if (future.isNotEmpty()) {
                val skipped = future.maxByOrNull(::score) ?: future.first()
                return ResolvedTime(
                    publishedAt = skipped.at,
                    updatedAt = null,
                    precision = skipped.precision,
                    confidence = skipped.confidence,
                    source = skipped.source,
                    status = TimeStatus.SKIPPED,
                    raw = skipped.text,
                    zone = skipped.zone,
                    skipped = true
                )
            }
            return ResolvedTime(
                publishedAt = null,
                updatedAt = null,
                precision = TimePrecision.DAY,
                confidence = 0,
                source = null,
                status = TimeStatus.MISSING,
                raw = null,
                zone = null
            )
        }

        val status = when {
            chosen.at.isAfter(nearFutureEdge) -> TimeStatus.SCHEDULED

            chosen.precision == TimePrecision.DAY -> TimeStatus.DATE_ONLY

            chosen.source == TimeSource.UPDATED &&
                chosen.confidence >= MEDIUM_CONFIDENCE -> TimeStatus.UPDATED

            chosen.confidence >= MEDIUM_CONFIDENCE -> TimeStatus.EXACT

            else -> TimeStatus.LOW_CONFIDENCE
        }

        return ResolvedTime(
            publishedAt = chosen.at,
            updatedAt = updated?.at,
            precision = chosen.precision,
            confidence = chosen.confidence,
            source = chosen.source,
            status = status,
            raw = chosen.text,
            zone = chosen.zone
        )
    }

    private fun penalizeGeneratedFeedDates(
        stories: List<List<ParsedTime>>
    ): List<List<ParsedTime>> {
        val secondsByStory = mutableMapOf<Instant, MutableSet<Int>>()
        stories.forEachIndexed { index, candidates ->
            candidates
                .filter {
                    it.source == TimeSource.LIST &&
                        it.precision == TimePrecision.EXACT
                }
                .forEach { candidate ->
                    val second = candidate.at.truncatedTo(ChronoUnit.SECONDS)
                    secondsByStory.getOrPut(second) { mutableSetOf() }.add(index)
                }
        }
        val generatedSeconds = secondsByStory
            .filterValues { it.size >= 3 }
            .keys
        if (generatedSeconds.isEmpty()) return stories
        return stories.map { candidates ->
            candidates.map { candidate ->
                val generated = candidate.source == TimeSource.LIST &&
                    candidate.precision == TimePrecision.EXACT &&
                    candidate.at.truncatedTo(ChronoUnit.SECONDS) in generatedSeconds
                if (generated) {
                    candidate.copy(confidence = minOf(candidate.confidence, LOW_CONFIDENCE))
                } else {
                    candidate
                }
            }
        }
    }

    private fun precisionRank(precision: TimePrecision): Int = when (precision) {
        TimePrecision.EXACT -> 3
        TimePrecision.HOUR -> 2
        TimePrecision.DAY -> 1
    }

    private fun sourceRank(source: TimeSource?): Int = when (source) {
        TimeSource.PAGE -> 4
        TimeSource.META -> 3
        TimeSource.LIST -> 2
        TimeSource.UPDATED -> 1
        TimeSource.URL -> 0
        null -> -1
    }
}
