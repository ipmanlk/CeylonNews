package xyz.navinda.ceylonnews.data.diagnostics

import xyz.navinda.ceylonnews.data.health.SourceHealthState

/** One rejection reason and how many stored rejections carry it. */
data class RejectionReasonCount(val reason: String, val count: Int)

/** How many stored article bodies came from one extractor. */
data class ArticleResultCount(val extractor: String?, val count: Int)

/** One row of the per-pipeline support report. It never holds an address or article text. */
data class PipelineDiagnostics(
    val pipelineId: String,
    val sourceId: String,
    val sourceName: String,
    val language: String,
    val health: SourceHealthState,
    val enabled: Boolean,
    val detail: String?,
    val recipeVersion: Int?,
    val goodVersion: Int?,
    val undoneIn: Int?,
    val lastCheckedAt: Long?,
    val lastOkAt: Long?,
    val failures: Int,
    val lastFailureKind: String?,
    val pausedUntil: Long?,
    val itemsStored: Int,
    val rejectedItems: Int,
    val failedChecks: Int,
    val rejectedReasons: List<RejectionReasonCount>,
    val coverageRanges: Int,
    val coverageNewestAt: Long?,
    val coverageOldestAt: Long?,
    val heldCount: Int,
    val articlesWithText: Int,
    val articleResults: List<ArticleResultCount>
)

/** A date value the report may show, with the pipeline that stored it. */
data class DateSample(
    val pipelineId: String,
    val raw: String?,
    val status: String?,
    val origin: String?
)

/** Browser work counted since the process started, when a renderer supplies counts. */
data class BrowserRequestCount(
    val sourceId: String,
    val language: String,
    val kind: String,
    val allowed: Int,
    val blocked: Int,
    val placeholders: Int
)

/** Page renders since the process started, with the ones that failed and their total time. */
data class BrowserRenderCount(
    val sourceId: String,
    val language: String,
    val renders: Long,
    val failures: Long,
    val elapsedMillis: Long
)

/** The whole support report, reduced so no address, article text or reader state is in it. */
data class DiagnosticsReportData(
    val generatedAtMillis: Long,
    val bundleVersion: Int,
    val packagedVersion: Int?,
    val downloadedVersion: Int?,
    val highestSeen: Int,
    val lastCheckedAt: Long?,
    val lastUpdatedAt: Long?,
    val lastError: String?,
    val sourceCount: Int,
    val pipelineCount: Int,
    val pipelines: List<PipelineDiagnostics>,
    val dateSamples: List<DateSample>,
    val browserCounts: List<BrowserRequestCount>,
    val pausedHostCount: Int,
    val renderCounts: List<BrowserRenderCount> = emptyList()
)

/** Counts of stories a feed session is holding, or none when no session exists yet. */
fun interface HeldStoryCounts {
    fun heldFor(pipelineId: String): Int

    companion object {
        val None: HeldStoryCounts = HeldStoryCounts { 0 }
    }
}

/** Browser request counts from the hidden renderer, or none while it is not wired. */
fun interface BrowserRequestCounts {
    fun counts(): List<BrowserRequestCount>

    companion object {
        val None: BrowserRequestCounts = BrowserRequestCounts { emptyList() }
    }
}

/** Page render totals from the hidden renderer, or none while it is not wired. */
fun interface BrowserRenderCounts {
    fun counts(): List<BrowserRenderCount>

    companion object {
        val None: BrowserRenderCounts = BrowserRenderCounts { emptyList() }
    }
}

/** Keeps a stored error message readable without the address that caused it. */
object DiagnosticsRedaction {
    fun message(value: String?, maxLength: Int = 200): String? = value?.let {
        URL_PATTERN.matcher(it.replace(CONTROL_CHARS, " "))
            .replaceAll("[url]")
            .replace('\\', ' ')
            .replace('=', ' ')
            .trim()
            .take(maxLength)
    }

    private val CONTROL_CHARS = Regex("[\\p{Cc}\\p{Cf}]")

    private val URL_PATTERN = java.util.regex.Pattern.compile("(?i)https?://\\S+")
}
