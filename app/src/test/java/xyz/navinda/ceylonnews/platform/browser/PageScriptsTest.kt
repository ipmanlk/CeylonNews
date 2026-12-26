package xyz.navinda.ceylonnews.platform.browser

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PageScriptsTest {
    @Test
    fun `string literal is valid JSON and preserves every character`() {
        val value = "quote\" slash\\ line\nreturn\r tab\t back\u0008 form\u000C " +
            "script</script> & \u2028\u2029 nul\u0000"
        val literal = PageScripts.stringLiteral(value)

        assertEquals(value, Json.parseToJsonElement(literal).jsonPrimitive.content)
        assertFalse(literal.contains("</script>"))
        assertFalse(literal.contains("\u2028"))
        assertFalse(literal.contains("\u2029"))
        assertFalse(literal.contains("\n"))
    }

    @Test
    fun `list literal encodes selectors as JSON strings`() {
        val selectors = listOf(".ad", "div[data-x=\"1\"]", "line\nbreak")
        val literal = PageScripts.listLiteral(selectors)

        assertEquals(
            selectors,
            Json.parseToJsonElement(literal).jsonArray.map { it.jsonPrimitive.content }
        )
    }

    @Test
    fun `selector values cannot break out of the wait check`() {
        val selector = "x\") || true || document.querySelector(\"x"
        val script = PageScripts.waitCheck(selector)

        assertTrue(script.contains(PageScripts.stringLiteral(selector)))
        assertFalse(script.contains(selector))
        assertTrue(
            script.contains("document.querySelector(${PageScripts.stringLiteral(selector)})")
        )
        assertEquals(1, script.split(PageScripts.stringLiteral(selector)).size - 1)
    }

    @Test
    fun `dismiss selectors are encoded and scrolling is optional`() {
        val selector = ".ad\",\"#secret"
        val withoutScroll = PageScripts.actions(listOf(selector), scroll = false)
        val withScroll = PageScripts.actions(listOf(selector), scroll = true)

        assertTrue(withoutScroll.contains(PageScripts.listLiteral(listOf(selector))))
        assertFalse(withoutScroll.contains(selector))
        assertFalse(withoutScroll.contains("window.scrollTo"))
        assertTrue(withScroll.contains("window.scrollTo(0, document.body"))
    }

    @Test
    fun `quiet check clamps the wait to the allowed range`() {
        assertTrue(PageScripts.quietCheck(50_000).contains(">= 10000"))
        assertTrue(PageScripts.quietCheck(-1).contains(">= 0"))
        assertTrue(PageScripts.quietCheck(1500).contains(">= 1500"))
    }
}
