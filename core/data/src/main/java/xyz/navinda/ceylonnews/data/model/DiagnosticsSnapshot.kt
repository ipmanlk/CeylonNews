package xyz.navinda.ceylonnews.data.model

/** One publisher's refresh and archive status without database internals. */
data class SourceDiagnostic(
    val sourceId: String,
    val language: String,
    val failureCount: Int,
    val lastError: String?,
    val discoveredCount: Int,
    val acceptedCount: Int,
    val transferBytes: Long,
    val lastSuccessAt: Long?,
    val archiveType: String?,
    val gapState: String,
    val gapReason: String?,
    val depthExhausted: Boolean,
    val archiveEmptyPages: Int,
    val archiveFailures: Int,
    val archiveLastRunAt: Long?,
    val depthCursorAt: Long?
)

data class ExtractionOutcomeCount(
    val sourceId: String,
    val language: String,
    val outcome: String,
    val count: Int
)

data class TimestampDiagnosticSample(
    val sourceId: String,
    val language: String,
    val publishedRaw: String?,
    val timeStatus: String,
    val timeSource: String?
)

data class RejectionReasonCount(val name: String, val count: Int)

/** The support report inputs, already reduced to safe read models. */
data class DiagnosticsSnapshot(
    val sourceStates: List<SourceDiagnostic>,
    val extractionOutcomes: List<ExtractionOutcomeCount>,
    val timestamps: List<TimestampDiagnosticSample>,
    val rejectedReasons: List<RejectionReasonCount>
)
