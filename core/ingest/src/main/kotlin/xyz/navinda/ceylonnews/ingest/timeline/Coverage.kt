package xyz.navinda.ceylonnews.ingest.timeline

import java.time.Instant
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * A stretch of one list that is complete: every story the publisher listed between
 * [newestAt] and [oldestAt] is stored or was deliberately rejected.
 */
@Serializable
data class CoverageRange(
    @SerialName("list_id")
    val listId: String,
    @SerialName("newest_at")
    @Serializable(with = IsoInstantSerializer::class)
    val newestAt: Instant,
    @SerialName("oldest_at")
    @Serializable(with = IsoInstantSerializer::class)
    val oldestAt: Instant,
    val cursor: Cursor? = null,
    val end: EndEvidence? = null
) {
    /** Whether the publisher has nothing older than [oldestAt]. */
    val ended: Boolean get() = end != null
}

/**
 * Why a list reached its end. A list that ended has no frontier, so nothing older can
 * be missing from it.
 */
@Serializable
data class EndEvidence(
    val reason: EndReason,
    @SerialName("seen_at")
    @Serializable(with = IsoInstantSerializer::class)
    val seenAt: Instant,
    val detail: String? = null
)

@Serializable
enum class EndReason {
    /** The page that should hold older stories held none. */
    @SerialName("empty_page")
    EMPTY_PAGE,

    @SerialName("next_ended")
    NEXT_ENDED,

    @SerialName("date_ended")
    DATE_ENDED,

    @SerialName("segments_ended")
    SEGMENTS_ENDED,

    @SerialName("max_age")
    MAX_AGE
}
