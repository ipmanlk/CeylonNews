package xyz.navinda.ceylonnews.data.repository

data class RefreshReport(
    val sourcesVisited: Int,
    val sourcesSkipped: Int,
    val discovered: Int,
    val summariesStored: Int,
    val bodiesStored: Int,
    val rejected: Int,
    val failures: List<String>
) {
    /** Sources that were actually attempted rather than skipped by backoff. */
    val attempted: Int get() = (sourcesVisited - sourcesSkipped).coerceAtLeast(0)

    /** True when every attempted publisher failed, so the pass produced nothing. */
    val completeFailure: Boolean get() = attempted > 0 && failures.size >= attempted

    /** The publisher failures as one line callers can show or log. */
    val failureSummary: String? get() = failures.takeIf { it.isNotEmpty() }?.joinToString("; ")
}

/** A refresh pass whose every attempted publisher failed, with its report attached. */
class RefreshFailedException(val report: RefreshReport) :
    Exception(
        report.failureSummary ?: "refresh_failed"
    )

internal data class SourceRefreshResult(
    val skipped: Boolean = false,
    val discovered: Int = 0,
    val summariesStored: Int = 0,
    val bodiesStored: Int = 0,
    val rejected: Int = 0,
    val failure: String? = null
)
