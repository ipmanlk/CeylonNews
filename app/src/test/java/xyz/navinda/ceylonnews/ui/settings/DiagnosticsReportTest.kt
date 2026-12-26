package xyz.navinda.ceylonnews.ui.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.data.model.ExtractionOutcomeCount
import xyz.navinda.ceylonnews.data.model.RejectionReasonCount
import xyz.navinda.ceylonnews.data.model.SourceDiagnostic
import xyz.navinda.ceylonnews.data.model.TimestampDiagnosticSample
import xyz.navinda.ceylonnews.ingest.net.policy.RenderCountSnapshot
import xyz.navinda.ceylonnews.ingest.net.policy.ResourceCountSnapshot
import xyz.navinda.ceylonnews.ingest.net.policy.ResourceDiagnosticsSnapshot
import xyz.navinda.ceylonnews.ingest.net.policy.ResourceType

class DiagnosticsReportTest {
    @Test
    fun `report contains useful counters without leaking validators urls or error text`() {
        val report = DiagnosticsReport.format(
            appVersion = "11.0.0",
            generatedAtUtc = "2026-12-04T12:00:00Z",
            bundleVersion = 4,
            sourceCount = 18,
            pipelineCount = 28,
            sourceStates = listOf(
                SourceDiagnostic(
                    sourceId = "bbc",
                    language = "en",
                    failureCount = 1,
                    lastError = "https://private.example/story?token=private-secret",
                    discoveredCount = 8,
                    acceptedCount = 6,
                    transferBytes = 1200,
                    lastSuccessAt = null,
                    archiveType = null,
                    gapState = "none",
                    gapReason = null,
                    depthExhausted = false,
                    archiveEmptyPages = 0,
                    archiveFailures = 0,
                    archiveLastRunAt = null,
                    depthCursorAt = null
                )
            ),
            extractionOutcomes = listOf(ExtractionOutcomeCount("bbc", "en", "content", 6)),
            timestamps = listOf(
                TimestampDiagnosticSample(
                    sourceId = "bbc",
                    language = "en",
                    publishedRaw = "2026-12-04\nhttps://private.example/story\ninjected=true",
                    timeStatus = "low",
                    timeSource = "meta"
                )
            ),
            rejectedReasons = listOf(RejectionReasonCount("quality_gate", 2)),
            resources = ResourceDiagnosticsSnapshot(
                resources = listOf(
                    ResourceCountSnapshot(
                        "bbc",
                        "en",
                        ResourceType.Image,
                        allowed = 1,
                        blocked = 2,
                        placeholders = 3,
                        placeholderBytes = 120
                    )
                ),
                renders = listOf(
                    RenderCountSnapshot("bbc", "en", count = 2, failures = 1, elapsedMillis = 500)
                )
            )
        )

        assertTrue(report.contains("app_version=11.0.0"))
        assertTrue(report.contains("last_error_category=other"))
        assertTrue(report.contains("outcome=content count=6"))
        assertTrue(report.contains("blocked=2 placeholders=3 placeholder_bytes=120"))
        assertTrue(report.contains("average_ms=250"))
        assertTrue(report.contains("resource_bytes_avoided=unavailable"))
        assertFalse(report.contains("private-etag"))
        assertFalse(report.contains("private-modified"))
        assertFalse(report.contains("private-secret"))
        assertFalse(report.contains("https://private.example"))
        assertFalse(report.lines().any { it.startsWith("injected") })
    }
}
