package xyz.navinda.ceylonnews.ingest.time

import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** The timestamp fields one stored article keeps. */
data class ResolvedTime(
    val publishedAt: Instant?,
    val precision: TimePrecision,
    val confidence: TimeConfidence,
    val source: TimeSource?,
    val kind: TimeKind,
    val status: TimeStatus,
    val raw: String?,
    val zone: ZoneId?,
    val updatedAt: Instant?,
    val sortAt: Instant
) {
    /** A trusted date may drive a relative label; a low one may only show a day. */
    val trusted: Boolean
        get() = status == TimeStatus.Exact || status == TimeStatus.Updated ||
            status == TimeStatus.DateOnly

    val dateOnly: Boolean get() = precision == TimePrecision.Day
}

object TimeResolver {
    fun resolve(
        candidates: List<ParsedTime>,
        firstSeen: Instant,
        now: Instant,
        feedPosition: Int = 0
    ): ResolvedTime {
        val adjusted = penalizeFeedBatch(candidates)
        val published = adjusted.filter { it.kind == TimeKind.Published }.maxByOrNull(::score)
        val updated = adjusted.filter { it.kind == TimeKind.Updated }.maxByOrNull(::score)
        val chosen = published ?: updated
        if (chosen == null) {
            return ResolvedTime(
                publishedAt = null,
                precision = TimePrecision.Day,
                confidence = TimeConfidence.None,
                source = null,
                kind = TimeKind.Added,
                status = TimeStatus.Missing,
                raw = null,
                zone = null,
                updatedAt = null,
                sortAt = firstSeen.minusSeconds(feedPosition.toLong().coerceAtLeast(0))
            )
        }
        val status = statusOf(chosen, now)
        val batch = chosen.source == TimeSource.FeedPublished &&
            chosen.confidence == TimeConfidence.Low
        return ResolvedTime(
            publishedAt = chosen.instant,
            precision = chosen.precision,
            confidence = chosen.confidence,
            source = chosen.source,
            kind = chosen.kind,
            status = status,
            raw = chosen.raw,
            zone = chosen.zone,
            updatedAt = updated?.instant,
            sortAt = sortAtFor(chosen.instant, status, firstSeen, now, feedPosition, batch)
        )
    }

    /**
     * Merges a new parse into a stored row. A higher-confidence value wins; a
     * lower one never replaces what is already stored. The publisher's updated
     * time is kept even when the published time does not change.
     */
    fun merge(
        existing: ResolvedTime,
        candidates: List<ParsedTime>,
        firstSeen: Instant,
        now: Instant,
        feedPosition: Int = 0
    ): ResolvedTime {
        val incoming = resolve(candidates, firstSeen, now, feedPosition)
        if (incoming.publishedAt == null) {
            return existing.copy(
                updatedAt = later(existing.updatedAt, incoming.updatedAt),
                sortAt = existing.sortAt
            )
        }
        if (existing.publishedAt == null) {
            return incoming.copy(updatedAt = later(existing.updatedAt, incoming.updatedAt))
        }
        val keepExisting = when {
            incoming.confidence.value < existing.confidence.value -> true
            incoming.confidence.value > existing.confidence.value -> false
            existing.kind == TimeKind.Published && incoming.kind == TimeKind.Updated -> true
            existing.kind == TimeKind.Updated && incoming.kind == TimeKind.Published -> false
            incoming.precision.rank < existing.precision.rank -> true
            incoming.precision.rank > existing.precision.rank -> false
            sourceRank(incoming.source) < sourceRank(existing.source) -> true
            else -> false
        }
        val chosen = if (keepExisting) existing else incoming
        val status = statusOf(chosen, now)
        val batch = chosen.source == TimeSource.FeedPublished &&
            chosen.confidence == TimeConfidence.Low
        return chosen.copy(
            status = status,
            updatedAt = later(existing.updatedAt, incoming.updatedAt),
            sortAt = sortAtFor(
                chosen.publishedAt,
                status,
                firstSeen,
                now,
                feedPosition,
                batch
            )
        )
    }

    /**
     * Feeds that stamp every item with the same instant are generated, not
     * published times. Downgrading them lets the page date win.
     */
    fun penalizeFeedBatch(candidates: List<ParsedTime>): List<ParsedTime> {
        val feedDates = candidates.filter {
            it.source == TimeSource.FeedPublished && it.kind == TimeKind.Published
        }
        if (feedDates.size < 3) return candidates
        if (feedDates.map { it.instant }.distinct().size != 1) return candidates
        return candidates.map {
            if (it.source == TimeSource.FeedPublished && it.kind == TimeKind.Published) {
                it.copy(confidence = TimeConfidence.Low)
            } else {
                it
            }
        }
    }

    private fun statusOf(value: ParsedTime, now: Instant): TimeStatus {
        if (value.instant.isAfter(now.plus(1, ChronoUnit.HOURS))) return TimeStatus.Future
        if (value.precision == TimePrecision.Day) return TimeStatus.DateOnly
        if (value.kind == TimeKind.Updated &&
            value.confidence.value >= TimeConfidence.Medium.value
        ) {
            return TimeStatus.Updated
        }
        if (value.confidence.value >= TimeConfidence.Medium.value) return TimeStatus.Exact
        return TimeStatus.LowConfidence
    }

    private fun statusOf(value: ResolvedTime, now: Instant): TimeStatus {
        if (value.publishedAt == null) return TimeStatus.Missing
        if (value.publishedAt.isAfter(now.plus(1, ChronoUnit.HOURS))) return TimeStatus.Future
        if (value.precision == TimePrecision.Day) return TimeStatus.DateOnly
        if (value.kind == TimeKind.Updated &&
            value.confidence.value >= TimeConfidence.Medium.value
        ) {
            return TimeStatus.Updated
        }
        if (value.confidence.value >= TimeConfidence.Medium.value) return TimeStatus.Exact
        return TimeStatus.LowConfidence
    }

    private fun sortAtFor(
        instant: Instant?,
        status: TimeStatus,
        firstSeen: Instant,
        now: Instant,
        feedPosition: Int,
        batch: Boolean
    ): Instant = when {
        status == TimeStatus.Future -> now

        instant == null || status == TimeStatus.Missing || batch ->
            firstSeen.minusSeconds(feedPosition.toLong().coerceAtLeast(0))

        else -> instant
    }

    private fun score(value: ParsedTime): Int =
        value.confidence.value * 100 + value.precision.rank * 10 + sourceRank(value.source)

    private fun sourceRank(source: TimeSource?): Int = when (source) {
        TimeSource.PageJsonLd -> 4

        TimeSource.PageMeta,
        TimeSource.PageTime -> 3

        TimeSource.FeedPublished,
        TimeSource.ListingPublished -> 2

        TimeSource.FeedUpdated,
        TimeSource.PageUpdated -> 1

        TimeSource.BodyDateline,
        TimeSource.UrlPattern -> 0

        null -> -1
    }

    private fun later(first: Instant?, second: Instant?): Instant? = when {
        first == null -> second
        second == null -> first
        second.isAfter(first) -> second
        else -> first
    }
}
