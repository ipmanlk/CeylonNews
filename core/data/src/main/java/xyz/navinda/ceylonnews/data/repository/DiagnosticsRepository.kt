package xyz.navinda.ceylonnews.data.repository

import javax.inject.Inject
import javax.inject.Singleton
import xyz.navinda.ceylonnews.data.db.CnDatabase
import xyz.navinda.ceylonnews.data.model.DiagnosticsSnapshot
import xyz.navinda.ceylonnews.data.model.ExtractionOutcomeCount
import xyz.navinda.ceylonnews.data.model.RejectionReasonCount
import xyz.navinda.ceylonnews.data.model.SourceDiagnostic
import xyz.navinda.ceylonnews.data.model.TimestampDiagnosticSample

/** Collects the support report without exposing database rows to the UI. */
@Singleton
class DiagnosticsRepository @Inject constructor(private val database: CnDatabase) {
    suspend fun snapshot(now: Long): DiagnosticsSnapshot {
        val states = database.sourceStateDao().snapshot()
        return DiagnosticsSnapshot(
            sourceStates = states.map { row ->
                SourceDiagnostic(
                    sourceId = row.sourceId,
                    language = row.language,
                    failureCount = row.failureCount,
                    lastError = row.lastError,
                    discoveredCount = row.discoveredCount,
                    acceptedCount = row.acceptedCount,
                    transferBytes = row.transferBytes,
                    lastSuccessAt = row.lastSuccessAt,
                    archiveType = row.archiveType,
                    gapState = row.gapState,
                    gapReason = row.gapReason,
                    depthExhausted = row.depthExhausted,
                    archiveEmptyPages = row.archiveEmptyPages,
                    archiveFailures = row.archiveFailures,
                    archiveLastRunAt = row.archiveLastRunAt,
                    depthCursorAt = row.depthCursorAt
                )
            },
            extractionOutcomes = database.articleDao().extractionDiagnostics().map { row ->
                ExtractionOutcomeCount(
                    sourceId = row.sourceId,
                    language = row.language,
                    outcome = row.outcome,
                    count = row.count
                )
            },
            timestamps = database.articleDao().timestampDiagnostics().map { row ->
                TimestampDiagnosticSample(
                    sourceId = row.sourceId,
                    language = row.language,
                    publishedRaw = row.publishedRaw,
                    timeStatus = row.timeStatus,
                    timeSource = row.timeSource
                )
            },
            rejectedReasons = database.rejectedUrlDao().diagnosticReasonCounts(now).map { row ->
                RejectionReasonCount(name = row.name, count = row.count)
            }
        )
    }
}
