package xyz.navinda.ceylonnews.ingest.net.policy

import org.junit.Assert.assertEquals
import org.junit.Test

class ResourceDiagnosticsTest {
    @Test
    fun `resource decisions and render outcomes are aggregated by source and language`() {
        val diagnostics = ResourceDiagnostics()
        diagnostics.recordResource("bbc", "en", ResourceType.Image, ResourceDecision.Block)
        diagnostics.recordResource(
            "bbc",
            "en",
            ResourceType.Image,
            ResourceDecision.Placeholder("image/png", byteArrayOf(1, 2, 3))
        )
        diagnostics.recordResource("bbc", "en", ResourceType.Script, ResourceDecision.Allow)
        diagnostics.recordRender("bbc", "en", 40, succeeded = true)
        diagnostics.recordRender("bbc", "en", 60, succeeded = false)

        val snapshot = diagnostics.snapshot()

        assertEquals(
            ResourceCountSnapshot(
                "bbc",
                "en",
                ResourceType.Image,
                allowed = 0,
                blocked = 1,
                placeholders = 1,
                placeholderBytes = 3
            ),
            snapshot.resources.first { it.type == ResourceType.Image }
        )
        assertEquals(
            RenderCountSnapshot("bbc", "en", count = 2, failures = 1, elapsedMillis = 100),
            snapshot.renders.single()
        )
    }
}
