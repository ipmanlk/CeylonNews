package xyz.navinda.ceylonnews.ui.settings

import java.time.Instant
import java.util.Locale
import java.util.regex.Pattern
import xyz.navinda.ceylonnews.data.diagnostics.DiagnosticsReportData

/**
 * Formats a user-requested support report. It carries counts, versions, reasons and a
 * short date sample, never an address, article text, reading history or saved state.
 */
internal object SourceDiagnosticsReport {
    fun format(appVersion: String, data: DiagnosticsReportData): String = buildString {
        appendLine("Ceylon News diagnostics")
        appendLine("app_version=${safeText(appVersion, 32)}")
        appendLine("generated_at_utc=${Instant.ofEpochMilli(data.generatedAtMillis)}")
        appendLine("source_bundle_version=${data.bundleVersion}")
        appendLine("packaged_bundle_version=${data.packagedVersion ?: "none"}")
        appendLine("downloaded_bundle_version=${data.downloadedVersion ?: "none"}")
        appendLine("highest_seen_bundle_version=${data.highestSeen}")
        appendLine("source_count=${data.sourceCount}")
        appendLine("pipeline_count=${data.pipelineCount}")
        appendLine("last_checked_ms=${data.lastCheckedAt ?: "unknown"}")
        appendLine("last_updated_ms=${data.lastUpdatedAt ?: "unknown"}")
        appendLine("last_error=${safeText(data.lastError ?: "none", 160)}")
        appendLine()

        appendLine("[source_health]")
        data.pipelines.forEach { pipeline ->
            append("pipeline=${safePipelineId(pipeline.pipelineId)}")
            append(" source=${safeToken(pipeline.sourceId)}")
            append(" language=${safeToken(pipeline.language)}")
            append(" state=${pipeline.health.name.lowercase(Locale.ROOT)}")
            append(" enabled=${pipeline.enabled}")
            append(" detail=${safeText(pipeline.detail ?: "none", 120)}")
            append(" recipe_version=${pipeline.recipeVersion ?: "none"}")
            append(" good_version=${pipeline.goodVersion ?: "none"}")
            append(" undone_in=${pipeline.undoneIn ?: "none"}")
            append(" last_checked_ms=${pipeline.lastCheckedAt ?: "unknown"}")
            append(" last_ok_ms=${pipeline.lastOkAt ?: "unknown"}")
            append(" failures=${pipeline.failures.coerceAtLeast(0)}")
            append(" failure_kind=${safeToken(pipeline.lastFailureKind ?: "none")}")
            append(" paused_until_ms=${pipeline.pausedUntil ?: "none"}")
            append(" items=${pipeline.itemsStored.coerceAtLeast(0)}")
            append(" rejected=${pipeline.rejectedItems.coerceAtLeast(0)}")
            append(" failed_checks=${pipeline.failedChecks.coerceAtLeast(0)}")
            append(" coverage_ranges=${pipeline.coverageRanges.coerceAtLeast(0)}")
            append(" coverage_newest_ms=${pipeline.coverageNewestAt ?: "unknown"}")
            append(" coverage_oldest_ms=${pipeline.coverageOldestAt ?: "unknown"}")
            append(" held=${pipeline.heldCount.coerceAtLeast(0)}")
            appendLine(" text_bodies=${pipeline.articlesWithText.coerceAtLeast(0)}")
        }
        if (data.pipelines.isEmpty()) appendLine("none")
        appendLine()

        appendLine("[rejection_reasons]")
        data.pipelines.forEach { pipeline ->
            pipeline.rejectedReasons.forEach { reason ->
                append("pipeline=${safePipelineId(pipeline.pipelineId)}")
                append(" reason=${safeText(reason.reason, 80)}")
                appendLine(" count=${reason.count.coerceAtLeast(0)}")
            }
        }
        if (data.pipelines.all { it.rejectedReasons.isEmpty() }) appendLine("none")
        appendLine()

        appendLine("[article_results]")
        data.pipelines.forEach { pipeline ->
            pipeline.articleResults.forEach { result ->
                append("pipeline=${safePipelineId(pipeline.pipelineId)}")
                append(" extractor=${safeToken(result.extractor ?: "none")}")
                appendLine(" count=${result.count.coerceAtLeast(0)}")
            }
        }
        if (data.pipelines.all { it.articleResults.isEmpty() }) appendLine("none")
        appendLine()

        appendLine("[timestamp_sample_max_10]")
        data.dateSamples.take(10).forEach { sample ->
            append("pipeline=${safePipelineId(sample.pipelineId)}")
            append(" status=${safeToken(sample.status ?: "unknown")}")
            append(" origin=${safeToken(sample.origin ?: "unknown")}")
            appendLine(" raw_date=${safeText(sample.raw.orEmpty(), 80)}")
        }
        if (data.dateSamples.isEmpty()) appendLine("none")
        appendLine()

        appendLine("[browser_requests_since_process_start]")
        data.browserCounts.forEach { row ->
            append("source=${safeToken(row.sourceId)}")
            append(" language=${safeToken(row.language)}")
            append(" type=${safeToken(row.kind)}")
            append(" allowed=${row.allowed.coerceAtLeast(0)}")
            append(" blocked=${row.blocked.coerceAtLeast(0)}")
            appendLine(" placeholders=${row.placeholders.coerceAtLeast(0)}")
        }
        if (data.browserCounts.isEmpty()) appendLine("none")
        appendLine()

        appendLine("[page_renders_since_process_start]")
        data.renderCounts.forEach { row ->
            append("source=${safeToken(row.sourceId)}")
            append(" language=${safeToken(row.language)}")
            append(" renders=${row.renders.coerceAtLeast(0)}")
            append(" failures=${row.failures.coerceAtLeast(0)}")
            appendLine(" elapsed_ms=${row.elapsedMillis.coerceAtLeast(0)}")
        }
        if (data.renderCounts.isEmpty()) appendLine("none")
        appendLine()

        appendLine("paused_host_count=${data.pausedHostCount.coerceAtLeast(0)}")
    }

    /** A stored failure message reduced to one line without an address. */
    fun errorText(value: String): String = safeText(value, 160)

    private fun safeToken(value: String): String = value
        .lowercase(Locale.ROOT)
        .takeIf(SAFE_TOKEN::matches)
        ?: "unknown"

    private fun safePipelineId(value: String): String = value
        .lowercase(Locale.ROOT)
        .takeIf(PIPELINE_ID::matches)
        ?: "unknown"

    private fun safeText(value: String, maxLength: Int): String = URL_PATTERN
        .matcher(value.replace(CONTROL_CHARS, " "))
        .replaceAll("[url]")
        .replace('\\', ' ')
        .replace('=', ' ')
        .trim()
        .take(maxLength)

    private val SAFE_TOKEN = Regex("[a-z0-9_-]{1,64}")

    private val PIPELINE_ID = Regex("[a-z0-9_-]+/[a-z0-9_-]+")

    private val CONTROL_CHARS = Regex("[\\p{Cc}\\p{Cf}]")

    private val URL_PATTERN = Pattern.compile("(?i)https?://\\S+")
}
