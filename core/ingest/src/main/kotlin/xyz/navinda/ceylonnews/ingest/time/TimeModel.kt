package xyz.navinda.ceylonnews.ingest.time

import java.time.Instant
import java.time.ZoneId
import java.util.Locale

enum class TimePrecision(val rank: Int) {
    Day(1),
    Minute(2),
    Instant(3)
}

enum class TimeConfidence(val value: Int) {
    None(0),
    Low(1),
    Medium(2),
    High(3)
}

enum class TimeKind {
    Published,
    Updated,
    Added
}

enum class TimeStatus {
    Exact,
    Updated,
    DateOnly,
    LowConfidence,
    Future,
    Missing
}

enum class TimeSource {
    FeedPublished,
    ListingPublished,
    FeedUpdated,
    PageJsonLd,
    PageMeta,
    PageTime,
    PageUpdated,
    BodyDateline,
    UrlPattern
}

data class TimeContext(
    val sourceZone: ZoneId = ZoneId.of("Asia/Colombo"),
    val now: Instant = Instant.now(),
    val extraFormats: List<String> = emptyList(),
    /** Ambiguous abbreviations the source has explicitly defined, e.g. IST → +05:30. */
    val zoneAbbreviations: Map<String, String> = emptyMap(),
    /** The publisher's language, used for localized month and weekday names. */
    val locale: Locale = Locale.ENGLISH
)

data class ParsedTime(
    val instant: Instant,
    val precision: TimePrecision,
    val confidence: TimeConfidence,
    val source: TimeSource,
    val kind: TimeKind,
    val raw: String,
    val zone: ZoneId,
    val zoneExplicit: Boolean
)
