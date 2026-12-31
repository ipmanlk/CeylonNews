package xyz.navinda.ceylonnews.platform.browser

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.net.BotChecks
import xyz.navinda.ceylonnews.ingest.recipe.BrowserCapture
import xyz.navinda.ceylonnews.ingest.recipe.RecipePattern

class RenderPayloadTest {
    @Test
    fun `page payload is decoded from the evaluator result`() {
        val inner = buildJsonObject {
            put("title", "Story")
            put("text", "Body")
            put("html", "<p>Body</p>")
            put("url", "https://news.lk/story/1")
        }.toString()
        val encoded = JsonPrimitive(inner).toString()

        val payload = RenderPayloads.parsePage(encoded)

        assertNotNull(payload)
        assertEquals("Story", payload?.title)
        assertEquals("Body", payload?.text)
        assertEquals("<p>Body</p>", payload?.html)
        assertEquals("https://news.lk/story/1", payload?.url)
    }

    @Test
    fun `broken or empty payloads give no page`() {
        assertNull(RenderPayloads.parsePage(null))
        assertNull(RenderPayloads.parsePage(""))
        assertNull(RenderPayloads.parsePage("null"))
        assertNull(RenderPayloads.parsePage("not json"))
        assertNull(RenderPayloads.parsePage("[1,2]"))
    }

    @Test
    fun `capture chooses dom or text content`() {
        val payload = RenderPagePayload(
            title = "Story",
            text = "Plain body",
            html = "<p>Plain body</p>",
            url = null
        )

        assertEquals("<p>Plain body</p>", RenderPayloads.capture(payload, BrowserCapture.DOM))
        assertEquals("Plain body", RenderPayloads.capture(payload, BrowserCapture.TEXT))
    }

    @Test
    fun `output limit counts utf8 bytes`() {
        val limit = RenderPayloads.MAX_OUTPUT_BYTES
        assertFalse(RenderPayloads.outputTooLarge("a".repeat(limit)))
        assertTrue(RenderPayloads.outputTooLarge("a".repeat(limit + 1)))
        val wide = "\u0d85".repeat(limit / 3 + 1)
        assertTrue(RenderPayloads.outputTooLarge(wide))
    }

    @Test
    fun `challenge probe becomes html for the shared bot check`() {
        val checks = BotChecks(
            title = listOf(RecipePattern("(?i)^just a moment\\.?$")),
            text = listOf(RecipePattern("(?i)verify you are human")),
            script = listOf(RecipePattern("(?i)_cf_chl_opt"))
        )

        val titleProbe = ChallengeProbePayload(
            title = "Just a moment... | Cloudflare",
            text = "",
            scripts = ""
        )
        assertTrue(checks.matches(RenderPayloads.challengeHtml(titleProbe)))

        val textProbe = ChallengeProbePayload(
            title = "Notice",
            text = "Please verify you are human to continue.",
            scripts = ""
        )
        assertTrue(checks.matches(RenderPayloads.challengeHtml(textProbe)))

        val scriptProbe = ChallengeProbePayload(
            title = "Loading",
            text = "",
            scripts = "window._cf_chl_opt = {};</script>"
        )
        val html = RenderPayloads.challengeHtml(scriptProbe)
        assertTrue(html.contains("<\\/script>"))
        assertTrue(checks.matches(html))

        val article = ChallengeProbePayload(
            title = "A guide to CAPTCHA",
            text = "This article explains how CAPTCHA works.",
            scripts = ""
        )
        val escaped = RenderPayloads.challengeHtml(
            article.copy(title = "A <b>guide</b> & notes", scripts = "var a = '</script>';")
        )
        assertTrue(escaped.contains("&lt;b&gt;guide&lt;/b&gt; &amp; notes"))
        assertFalse(checks.matches(escaped))
    }

    @Test
    fun `probe payload is decoded from the evaluator result`() {
        val inner = buildJsonObject {
            put("title", "Checking")
            put("text", "Wait")
            put("scripts", "var x = 1;")
        }.toString()
        val probe = RenderPayloads.parseProbe(JsonPrimitive(inner).toString())

        assertNotNull(probe)
        assertEquals("Checking", probe?.title)
        assertEquals("Wait", probe?.text)
        assertEquals("var x = 1;", probe?.scripts)
    }
}
