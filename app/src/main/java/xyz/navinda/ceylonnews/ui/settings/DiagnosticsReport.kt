package xyz.navinda.ceylonnews.ui.settings

import java.util.Locale
import java.util.regex.Pattern
import xyz.navinda.ceylonnews.data.model.ExtractionOutcomeCount
import xyz.navinda.ceylonnews.data.model.RejectionReasonCount
import xyz.navinda.ceylonnews.data.model.SourceDiagnostic
import xyz.navinda.ceylonnews.data.model.TimestampDiagnosticSample
import xyz.navinda.ceylonnews.ingest.net.policy.ResourceDiagnosticsSnapshot

/** Formats a user-requested support report without URLs, validators or raw errors. */
internal object DiagnosticsReport {
    fun format(
        appVersion: String,
        generatedAtUtc: String,
        bundleVersion: Long,
        sourceCount: Int,
        pipelineCount: Int,
        sourceStates: List<SourceDiagnostic>,
        extractionOutcomes: List<ExtractionOutcomeCount>,
        timestamps: List<TimestampDiagnosticSample>,
        rejectedReasons: List<RejectionReasonCount>,
        resources: ResourceDiagnosticsSnapshot
    ): String = buildString {
        appendLine("Ceylon News diagnostics")
        appendLine("app_version=${safeText(appVersion, 32)}")
        appendLine("generated_at_utc=${safeText(generatedAtUtc, 40)}")
        appendLine("source_bundle_version=$bundleVersion")
        appendLine("source_count=$sourceCount")
        appendLine("pipeline_count=$pipelineCount")
        appendLine("observed_pipeline_count=${sourceStates.size}")
        appendLine("resource_window=process_lifetime")
        appendLine("resource_bytes_avoided=unavailable")
        appendLine()

        appendLine("[source_refresh]")
        sourceStates.sortedWith(compareBy({ it.sourceId }, { it.language })).forEach { row ->
            append("source=${safeToken(row.sourceId)}")
            append(" language=${safeToken(row.language)}")
            append(" failures=${row.failureCount.coerceAtLeast(0)}")
            append(" last_error_category=${errorCategory(row.lastError)}")
            append(" discovered=${row.discoveredCount.coerceAtLeast(0)}")
            append(" accepted=${row.acceptedCount.coerceAtLeast(0)}")
            append(" transfer_bytes=${row.transferBytes.coerceAtLeast(0)}")
            appendLine(" last_success_ms=${row.lastSuccessAt ?: "unknown"}")
        }
        if (sourceStates.isEmpty()) appendLine("no_refresh_state")
        appendLine()

        appendLine("[archive]")
        sourceStates.withIndex().sortedBy { it.value.sourceId + it.value.language }
            .forEach { (_, row) ->
                append("source=${safeToken(row.sourceId)}")
                append(" language=${safeToken(row.language)}")
                append(" type=${safeToken(row.archiveType ?: "none")}")
                append(" gap_state=${safeToken(row.gapState)}")
                append(" gap_reason=${safeToken(row.gapReason ?: "none")}")
                append(" depth_exhausted=${row.depthExhausted}")
                append(" empty_pages=${row.archiveEmptyPages.coerceAtLeast(0)}")
                append(" failures=${row.archiveFailures.coerceAtLeast(0)}")
                append(" last_run_ms=${row.archiveLastRunAt ?: "unknown"}")
                appendLine(" cursor_ms=${row.depthCursorAt ?: "unknown"}")
            }
        if (sourceStates.isEmpty()) appendLine("no_archive_state")
        appendLine()

        appendLine("[extraction_outcomes]")
        extractionOutcomes.forEach { row ->
            append("source=${safeToken(row.sourceId)}")
            append(" language=${safeToken(row.language)}")
            appendLine(" outcome=${safeToken(row.outcome)} count=${row.count.coerceAtLeast(0)}")
        }
        if (extractionOutcomes.isEmpty()) appendLine("none")
        appendLine()

        appendLine("[active_rejection_reasons]")
        rejectedReasons.sortedByDescending { it.count }.forEach { row ->
            appendLine("reason=${safeToken(row.name)} count=${row.count.coerceAtLeast(0)}")
        }
        if (rejectedReasons.isEmpty()) appendLine("none")
        appendLine()

        appendLine("[timestamp_diagnostics_sample_max_10]")
        timestamps.take(10).forEach { row ->
            append("source=${safeToken(row.sourceId)}")
            append(" language=${safeToken(row.language)}")
            append(" status=${safeToken(row.timeStatus)}")
            append(" origin=${safeToken(row.timeSource ?: "unknown")}")
            appendLine(" raw_date=${safeText(row.publishedRaw.orEmpty(), 80)}")
        }
        if (timestamps.isEmpty()) appendLine("none")
        appendLine()

        appendLine("[browser_resource_decisions_since_process_start]")
        resources.resources.forEach { row ->
            append("source=${safeToken(row.sourceId)}")
            append(" language=${safeToken(row.language)}")
            append(" type=${safeToken(row.type.name)}")
            append(" allowed=${row.allowed.coerceAtLeast(0)}")
            append(" blocked=${row.blocked.coerceAtLeast(0)}")
            append(" placeholders=${row.placeholders.coerceAtLeast(0)}")
            appendLine(" placeholder_bytes=${row.placeholderBytes.coerceAtLeast(0)}")
        }
        if (resources.resources.isEmpty()) appendLine("none")
        appendLine()

        appendLine("[browser_render_timing_since_process_start]")
        resources.renders.forEach { row ->
            val average = if (row.count > 0) row.elapsedMillis / row.count else 0
            append("source=${safeToken(row.sourceId)}")
            append(" language=${safeToken(row.language)}")
            append(" renders=${row.count.coerceAtLeast(0)}")
            append(" failures=${row.failures.coerceAtLeast(0)}")
            appendLine(" average_ms=${average.coerceAtLeast(0)}")
        }
        if (resources.renders.isEmpty()) appendLine("none")
    }

    private fun errorCategory(value: String?): String {
        val token = value?.substringBefore(':')?.trim()?.lowercase(Locale.ROOT)
        return when (token) {
            "network", "http", "robots", "timeout", "parse", "toolarge", "browserunavailable",
            "blocked", "gate" -> token

            null, "" -> "none"

            else -> "other"
        }
    }

    private fun safeToken(value: String): String = value
        .lowercase(Locale.ROOT)
        .takeIf(SAFE_TOKEN::matches)
        ?: "unknown"

    private fun safeText(value: String, maxLength: Int): String = URL_PATTERN
        .matcher(value.replace(CONTROL_CHARS, " "))
        .replaceAll("[url]")
        .replace('\\', ' ')
        .replace('=', ' ')
        .trim()
        .take(maxLength)

    private val SAFE_TOKEN = Regex("[a-z0-9_-]{1,64}")
    private val CONTROL_CHARS = Regex("[\\p{Cc}\\p{Cf}]")
    private val URL_PATTERN = Pattern.compile("(?i)https?://\\S+")
}
