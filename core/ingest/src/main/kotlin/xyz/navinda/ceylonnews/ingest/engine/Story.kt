package xyz.navinda.ceylonnews.ingest.engine

import java.time.Instant

/**
 * One way of naming a story. Every item carries the URL key; the publisher's own id is
 * added when the list gives one.
 */
data class ArticleKey(val value: String, val kind: ArticleKeyKind = ArticleKeyKind.URL)

enum class ArticleKeyKind {
    URL,
    PUBLISHER
}

/** A saved list answer validator, so `latest` can ask whether anything changed. */
data class Validators(val etag: String? = null, val lastModified: String? = null)

/**
 * A date that was read from a list, a page, a feed or the address, with how exact and
 * how trusted it is. The original text and zone are kept for diagnostics.
 */
data class ParsedTime(
    val at: Instant,
    val precision: TimePrecision,
    val source: TimeSource,
    val confidence: Int,
    val text: String? = null,
    val zone: String? = null
)

/** How precise a date is. A date-only value never shows a clock time. */
enum class TimePrecision {
    EXACT,
    HOUR,
    DAY
}

/** Where a date came from, most trusted first. */
enum class TimeSource {
    PAGE,
    META,
    LIST,
    UPDATED,
    URL
}

/** An image address, with its size when the page states one. */
data class ImageRef(val url: String, val width: Int? = null, val height: Int? = null)
