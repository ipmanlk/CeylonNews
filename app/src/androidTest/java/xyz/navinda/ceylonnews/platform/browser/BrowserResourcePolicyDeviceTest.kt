package xyz.navinda.ceylonnews.platform.browser

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import xyz.navinda.ceylonnews.ingest.discovery.BrowserRenderMode
import xyz.navinda.ceylonnews.ingest.discovery.BrowserRenderRequest
import xyz.navinda.ceylonnews.ingest.net.policy.ResourceDecision
import xyz.navinda.ceylonnews.ingest.net.policy.ResourceRequest
import xyz.navinda.ceylonnews.ingest.net.policy.ResourceType

@RunWith(AndroidJUnit4::class)
class BrowserResourcePolicyDeviceTest {
    @Test
    fun knownAdResourcesAreBlockedOrReplacedWithATransparentPixel() {
        val request = BrowserRenderRequest(
            url = "https://news.example.com/story",
            mode = BrowserRenderMode.Dom,
            allowImages = true,
            allowScripts = emptyList(),
            allowXhr = emptyList(),
            siteHost = "news.example.com"
        )
        val policy = request.resourcePolicy()

        assertEquals(
            ResourceDecision.Block,
            policy.decide(
                ResourceRequest(
                    "https://securepubads.g.doubleclick.net/gampad/ad.js",
                    ResourceType.Script
                )
            )
        )
        val image = policy.decide(
            ResourceRequest(
                "https://pagead2.googlesyndication.com/pagead/imgad?id=fixture.png",
                ResourceType.Image
            )
        )
        assertTrue(image is ResourceDecision.Placeholder)
        assertEquals("image/png", (image as ResourceDecision.Placeholder).mimeType)
    }

    @Test
    fun publicSuffixRulesKeepSiblingDomainsOutsideThePublisherScope() {
        val request = BrowserRenderRequest(
            url = "https://news.example.co.jp/story",
            mode = BrowserRenderMode.Dom,
            allowImages = false,
            allowScripts = emptyList(),
            allowXhr = emptyList(),
            siteHost = "news.example.co.jp"
        )
        val policy = request.resourcePolicy()

        assertEquals("example.co.jp", policy.siteHost)
        assertTrue(policy.isSiteHost("cdn.example.co.jp"))
        assertFalse(policy.isSiteHost("attacker.co.jp"))
    }
}
