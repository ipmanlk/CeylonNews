package xyz.navinda.ceylonnews.platform.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.discovery.BrowserRenderMode

class BrowserJavascriptTest {
    @Test
    fun `document start script rules contain origins without paths`() {
        assertEquals(
            setOf("https://www.example.com", "https://*.www.example.com"),
            BrowserJavascript.originRules("www.example.com")
        )
    }

    @Test
    fun `raw body rendering returns visible source text`() {
        assertEquals(
            "<rss><item>Story</item></rss>",
            BrowserJavascript.renderedContent(
                BrowserRenderMode.RawBody,
                "<rss><item>Story</item></rss>",
                "<html><body><pre>&lt;rss&gt;</pre></body></html>"
            )
        )
        assertEquals(
            "<html><body>Story</body></html>",
            BrowserJavascript.renderedContent(
                BrowserRenderMode.Dom,
                "Story",
                "<html><body>Story</body></html>"
            )
        )
    }

    @Test
    fun `article references to captcha do not trigger challenge detection`() {
        assertFalse(
            BrowserJavascript.isChallenge(
                "A guide to CAPTCHA protection",
                "This article explains how CAPTCHA works.",
                "<article>CAPTCHA</article>"
            )
        )
        assertTrue(
            BrowserJavascript.isChallenge(
                "Checking your browser",
                "Please wait while we verify you are human.",
                "<html><body>Checking your browser</body></html>"
            )
        )
    }

    @Test
    fun `sucuri javascript redirect page is a challenge`() {
        assertTrue(
            BrowserJavascript.isChallenge(
                "You are being redirected...",
                "Javascript is required. Please enable javascript before you are allowed " +
                    "to see this page.",
                """
                    <html><noscript>Javascript is required.</noscript>
                    <script>var sucuri_cloudproxy_js='';</script></html>
                """.trimIndent()
            )
        )
    }

    @Test
    fun `article mentioning sucuri does not trigger challenge detection`() {
        assertFalse(
            BrowserJavascript.isChallenge(
                "A guide to website redirects",
                "The article describes the sucuri_cloudproxy_js challenge.",
                "<article>JavaScript is required to run the sample safely.</article>"
            )
        )
    }
}
