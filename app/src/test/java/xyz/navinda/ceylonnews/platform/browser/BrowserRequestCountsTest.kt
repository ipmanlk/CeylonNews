package xyz.navinda.ceylonnews.platform.browser

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.diagnostics.BrowserRequestCount
import xyz.navinda.ceylonnews.ingest.net.policy.ResourceDiagnostics
import xyz.navinda.ceylonnews.ingest.net.policy.ResourceRequest
import xyz.navinda.ceylonnews.ingest.net.policy.ResourceType
import xyz.navinda.ceylonnews.ingest.recipe.Browser

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class BrowserRequestCountsTest {
    @Test
    fun `each resource decision of a page policy is counted by source and type`() {
        val diagnostics = ResourceDiagnostics()
        val policy = renderResourcePolicy(
            "https://news.lk/story",
            Browser(),
            setOf("ads.example.lk")
        ) { type, decision -> diagnostics.recordResource("ada", "", type, decision) }
        assertNotNull(policy)
        val checked = checkNotNull(policy)

        checked.decide(ResourceRequest("https://news.lk/site.css", ResourceType.StyleSheet, false))
        checked.decide(ResourceRequest("https://ads.example.lk/tag.js", ResourceType.Script, false))

        assertEquals(
            listOf(
                BrowserRequestCount("ada", "", "StyleSheet", 1, 0, 0),
                BrowserRequestCount("ada", "", "Script", 0, 1, 0)
            ),
            diagnostics.snapshot().browserRequestCounts()
        )
    }
}
