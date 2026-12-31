package xyz.navinda.ceylonnews.ingest.net.policy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ResourcePolicyTest {
    private val policy = ResourcePolicy(
        blockedHosts = setOf("doubleclick.net", "googletagmanager.com"),
        allowedScriptHosts = setOf("cdn.example.net"),
        allowedXhrHosts = setOf("firestore.googleapis.com"),
        siteHost = "bbc.com"
    )

    @Test
    fun `only the article document may take the main frame`() {
        assertEquals(
            ResourceDecision.Allow,
            policy.decide(ResourceRequest("https://www.bbc.com/news", ResourceType.Document, true))
        )
        assertEquals(
            ResourceDecision.Block,
            policy.decide(ResourceRequest("https://evil.example/news", ResourceType.Document, true))
        )
    }

    @Test
    fun `main frame redirects must remain on the source web origin`() {
        assertTrue(policy.allowsMainFrameUrl("https://news.bbc.com/story"))
        assertFalse(policy.allowsMainFrameUrl("https://evil.example/story"))
        assertFalse(policy.allowsMainFrameUrl("file:///private/story"))
        assertFalse(policy.allowsMainFrameUrl("not-a-url"))
    }

    @Test
    fun `third party scripts styles and requests use separate allowlists`() {
        assertEquals(
            ResourceDecision.Allow,
            policy.decide(ResourceRequest("https://www.bbc.com/app.js", ResourceType.Script))
        )
        assertEquals(
            ResourceDecision.Allow,
            policy.decide(ResourceRequest("https://cdn.example.net/app.js", ResourceType.Script))
        )
        assertEquals(
            ResourceDecision.Block,
            policy.decide(ResourceRequest("https://ads.example/track.js", ResourceType.Script))
        )
        assertEquals(
            ResourceDecision.Block,
            policy.decide(
                ResourceRequest("https://cdn.example.net/style.css", ResourceType.StyleSheet)
            )
        )
        assertEquals(
            ResourceDecision.Block,
            policy.decide(ResourceRequest("https://ads.example/style.css", ResourceType.StyleSheet))
        )
    }

    @Test
    fun `site styles and scripts are answered empty when they are not wanted`() {
        val style = ResourceRequest("https://www.bbc.com/site.css", ResourceType.StyleSheet)
        val script = ResourceRequest("https://www.bbc.com/app.js", ResourceType.Script)
        val answer = policy.decide(style) as ResourceDecision.Placeholder
        assertEquals("text/css", answer.mimeType)
        assertEquals(0, answer.bytes.size)

        val still = ResourcePolicy(
            blockedHosts = emptySet(),
            allowedScriptHosts = setOf("cdn.example.net"),
            siteHost = "bbc.com",
            allowStyles = true,
            allowSiteScripts = false
        )
        assertEquals(ResourceDecision.Allow, still.decide(style))
        assertEquals(
            "text/javascript",
            (still.decide(script) as ResourceDecision.Placeholder).mimeType
        )
        assertEquals(
            ResourceDecision.Allow,
            still.decide(ResourceRequest("https://cdn.example.net/app.js", ResourceType.Script))
        )
    }

    @Test
    fun `images are placeholders unless explicitly allowed`() {
        assertTrue(
            policy.decide(ResourceRequest("https://www.bbc.com/photo.jpg", ResourceType.Image))
                is ResourceDecision.Placeholder
        )
        assertTrue(
            policy.decide(
                ResourceRequest("https://ads.doubleclick.net/pixel.gif", ResourceType.Image)
            )
                is ResourceDecision.Placeholder
        )

        val withImages = ResourcePolicy(
            blockedHosts = emptySet(),
            allowedScriptHosts = emptySet(),
            siteHost = "bbc.com",
            allowImages = true
        )
        assertEquals(
            ResourceDecision.Allow,
            withImages.decide(ResourceRequest("https://www.bbc.com/photo.jpg", ResourceType.Image))
        )
        assertTrue(
            withImages.decide(
                ResourceRequest("https://cdn.example.net/photo.jpg", ResourceType.Image)
            )
                is ResourceDecision.Placeholder
        )
        assertTrue(
            withImages.decide(ResourceRequest("https://ads.example/photo.jpg", ResourceType.Image))
                is ResourceDecision.Placeholder
        )
    }

    @Test
    fun `ad hosts are blocked before the resource type`() {
        assertEquals(
            ResourceDecision.Block,
            policy.decide(
                ResourceRequest("https://www.googletagmanager.com/gtm.js", ResourceType.Script)
            )
        )
        assertEquals(
            ResourceDecision.Block,
            policy.decide(ResourceRequest("https://www.doubleclick.net/ad", ResourceType.Other))
        )
    }

    @Test
    fun `media fonts iframes and sockets never load`() {
        listOf(
            ResourceRequest("https://www.bbc.com/clip.mp4", ResourceType.Media),
            ResourceRequest("https://www.bbc.com/font.woff2", ResourceType.Font),
            ResourceRequest("https://www.youtube.com/embed/abc", ResourceType.Iframe),
            ResourceRequest("wss://www.bbc.com/socket", ResourceType.WebSocket),
            ResourceRequest("https://www.bbc.com/events", ResourceType.EventStream)
        ).forEach { request ->
            assertEquals(request.toString(), ResourceDecision.Block, policy.decide(request))
        }
    }

    @Test
    fun `article xhr requires a separate third party host allowlist`() {
        assertEquals(
            ResourceDecision.Allow,
            policy.decide(ResourceRequest("https://www.bbc.com/api/story", ResourceType.Xhr))
        )
        assertEquals(
            ResourceDecision.Block,
            policy.decide(ResourceRequest("https://cdn.example.net/api/story", ResourceType.Xhr))
        )
        assertEquals(
            ResourceDecision.Allow,
            policy.decide(
                ResourceRequest(
                    "https://firestore.googleapis.com/v1/query",
                    ResourceType.Xhr
                )
            )
        )
        assertEquals(
            ResourceDecision.Block,
            policy.decide(ResourceRequest("https://api.example/story", ResourceType.Xhr))
        )
    }

    @Test
    fun `subdomains belong to the site but lookalikes do not`() {
        assertTrue(policy.isSiteHost("www.bbc.com"))
        assertTrue(policy.isSiteHost("news.bbc.com"))
        assertFalse(policy.isSiteHost("notbbc.com"))
        assertFalse(policy.isSiteHost("bbc.com.evil.example"))
    }

    @Test
    fun `malformed and non web resource urls are blocked`() {
        listOf(
            ResourceRequest("://bad url", ResourceType.Script),
            ResourceRequest("not-a-url", ResourceType.Other),
            ResourceRequest("file:///private/article", ResourceType.Document, true)
        ).forEach { request ->
            assertEquals(request.toString(), ResourceDecision.Block, policy.decide(request))
        }
    }

    @Test
    fun `site host uses public suffix boundaries`() {
        val multiLabel = ResourcePolicy(
            blockedHosts = emptySet(),
            allowedScriptHosts = emptySet(),
            siteHost = "news.example.co.jp"
        )

        assertEquals("example.co.jp", multiLabel.siteHost)
        assertTrue(multiLabel.isSiteHost("cdn.example.co.jp"))
        assertFalse(multiLabel.isSiteHost("unrelated.co.jp"))
    }

    @Test
    fun `site host rejects public suffixes and IP addresses`() {
        assertTrue(
            runCatching {
                ResourcePolicy(emptySet(), emptySet(), siteHost = "co.uk")
            }.isFailure
        )
        assertTrue(
            runCatching {
                ResourcePolicy(emptySet(), emptySet(), siteHost = "127.0.0.1")
            }.isFailure
        )
    }
}
