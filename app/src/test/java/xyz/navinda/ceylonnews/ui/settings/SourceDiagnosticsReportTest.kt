package xyz.navinda.ceylonnews.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.data.diagnostics.ArticleResultCount
import xyz.navinda.ceylonnews.data.diagnostics.BrowserRenderCount
import xyz.navinda.ceylonnews.data.diagnostics.BrowserRequestCount
import xyz.navinda.ceylonnews.data.diagnostics.DateSample
import xyz.navinda.ceylonnews.data.diagnostics.DiagnosticsReportData
import xyz.navinda.ceylonnews.data.diagnostics.PipelineDiagnostics
import xyz.navinda.ceylonnews.data.diagnostics.RejectionReasonCount
import xyz.navinda.ceylonnews.data.health.SourceHealthState

class SourceDiagnosticsReportTest {
    @Test
    fun `the report carries counts versions reasons and state without addresses`() {
        val report = SourceDiagnosticsReport.format("1.2.3", data())

        assertTrue(report.contains("app_version=1.2.3"))
        assertTrue(report.contains("source_bundle_version=3"))
        assertTrue(report.contains("packaged_bundle_version=2"))
        assertTrue(report.contains("downloaded_bundle_version=3"))
        assertTrue(report.contains("pipeline_count=1"))
        assertTrue(report.contains("pipeline=ada/en"))
        assertTrue(report.contains("state=failing"))
        assertTrue(report.contains("enabled=true"))
        assertTrue(report.contains("detail=none"))
        assertTrue(report.contains("recipe_version=2"))
        assertTrue(report.contains("good_version=1"))
        assertTrue(report.contains("undone_in=3"))
        assertTrue(report.contains("failures=2"))
        assertTrue(report.contains("items=12"))
        assertTrue(report.contains("rejected=4"))
        assertTrue(report.contains("failed_checks=1"))
        assertTrue(report.contains("reason=check:title:min_chars count=2"))
        assertTrue(report.contains("extractor=page count=6"))
        assertTrue(report.contains("raw_date=2026-12-25 [url]"))
        assertTrue(report.contains("type=page allowed=5 blocked=2 placeholders=1"))
        assertTrue(report.contains("[page_renders_since_process_start]"))
        assertTrue(
            report.contains("source=ada language=en renders=9 failures=2 elapsed_ms=4100")
        )
        assertTrue(report.contains("paused_host_count=1"))
        assertTrue(report.contains("last_error=network: [url]"))

        assertFalse(report.contains("https://"))
        assertFalse(report.contains("http://"))
        assertFalse(report.contains("Secret title"))
        assertFalse(report.contains("Secret body"))
    }

    @Test
    fun `a stored error loses its address and control characters`() {
        assertEquals(
            "network: [url] failed",
            SourceDiagnosticsReport.errorText("network: https://p.example/x failed")
        )
        assertEquals("a b", SourceDiagnosticsReport.errorText("a\u0000b"))
    }

    private fun data(): DiagnosticsReportData = DiagnosticsReportData(
        generatedAtMillis = 1_700_000_000_000L,
        bundleVersion = 3,
        packagedVersion = 2,
        downloadedVersion = 3,
        highestSeen = 3,
        lastCheckedAt = 1_700_000_000_000L,
        lastUpdatedAt = 1_700_000_000_000L,
        lastError = "network: https://bad.example/x",
        sourceCount = 2,
        pipelineCount = 1,
        pipelines = listOf(
            PipelineDiagnostics(
                pipelineId = "ada/en",
                sourceId = "ada",
                sourceName = "Ada",
                language = "en",
                health = SourceHealthState.FAILING,
                enabled = true,
                detail = null,
                recipeVersion = 2,
                goodVersion = 1,
                undoneIn = 3,
                lastCheckedAt = 1_700_000_000_000L,
                lastOkAt = 1_699_999_000_000L,
                failures = 2,
                lastFailureKind = "http",
                pausedUntil = null,
                itemsStored = 12,
                rejectedItems = 4,
                failedChecks = 1,
                rejectedReasons = listOf(
                    RejectionReasonCount("check:title:min_chars", 2),
                    RejectionReasonCount("date:missing", 2)
                ),
                coverageRanges = 2,
                coverageNewestAt = 1_700_000_000_000L,
                coverageOldestAt = 1_699_000_000_000L,
                heldCount = 0,
                articlesWithText = 6,
                articleResults = listOf(ArticleResultCount("page", 6))
            )
        ),
        dateSamples = listOf(
            DateSample(
                pipelineId = "ada/en",
                raw = "2026-12-25 https://publisher.example/secret",
                status = "exact",
                origin = "listing"
            )
        ),
        browserCounts = listOf(BrowserRequestCount("ada", "en", "page", 5, 2, 1)),
        pausedHostCount = 1,
        renderCounts = listOf(BrowserRenderCount("ada", "en", 9, 2, 4100))
    )
}
