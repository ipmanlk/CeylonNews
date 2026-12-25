package xyz.navinda.ceylonnews.ingest.engine.text

/** Why a cleaning rule was not applied. */
enum class SkipReason {
    /** The match would delete over 40% of the body text. */
    OVER_40_PERCENT,

    /** The step would leave the text empty. */
    EMPTY_TEXT
}

/**
 * One rule the cleaner refused to apply. A recipe author reads these to see which
 * rule would have removed too much.
 */
data class Skip(
    val step: String,
    val rule: String,
    val reason: SkipReason,
    val share: Double? = null
)

/** A cleaned title or excerpt, with the steps that were skipped. */
data class TextResult(val text: String, val skips: List<Skip> = emptyList())

/**
 * One cleaned body. `textBefore` and `textAfter` count visible code points, so a
 * Sinhala or Tamil body is measured by its letters rather than its bytes.
 */
data class CleanResult(
    val html: String,
    val text: String,
    val skips: List<Skip> = emptyList(),
    val textBefore: Int = 0,
    val textAfter: Int = 0
) {
    /** A body that lost over 80% of its text means this source entry failed. */
    val failed: Boolean
        get() = textBefore > 0 && textAfter.toDouble() / textBefore.toDouble() < 0.2
}
