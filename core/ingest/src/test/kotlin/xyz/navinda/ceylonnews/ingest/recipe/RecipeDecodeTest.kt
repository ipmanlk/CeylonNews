package xyz.navinda.ceylonnews.ingest.recipe

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The decoder is strict: a field the format does not define fails that recipe. */
class RecipeDecodeTest {
    @Test
    fun `an unknown field at the top fails the recipe`() {
        assertFails(minimal().replaceFirst("{", """{"unknown": true,""")) { it.contains("unknown") }
    }

    @Test
    fun `an unknown field inside site fails the recipe`() {
        val text = minimal().replaceFirst(
            """"domains": ["example.lk"]""",
            """"domains": ["example.lk"], "extra": 1"""
        )
        assertFails(text) { it.contains("extra") }
    }

    @Test
    fun `an unknown field inside an extractor fails the recipe`() {
        val text = minimal().replaceFirst(
            """"url": {"css": "a", "attr": "href"}""",
            """"url": {"css": "a", "x": "y"}"""
        )
        assertFails(text) { it.contains("\"x\"") }
    }

    @Test
    fun `an unknown pager kind fails the recipe`() {
        val text = minimal().replaceFirst(
            """"none": "The older list has no dates"""",
            """"fetch": {"url": "https://example.lk/"},
            "parse": "latest",
            "lists": [{"id": "main"}],
            "pager": {"by": "sideways"}"""
        )
        assertFails(text) { it.contains("sideways") }
    }

    @Test
    fun `an absent value stays absent and a filled default is written back`() {
        val recipe = RecipeJson.format.decodeFromString(Recipe.serializer(), minimal())
        val encoded = RecipeJson.format.encodeToJsonElement(Recipe.serializer(), recipe).jsonObject

        val site = encoded.getValue("site").jsonObject
        assertEquals(setOf("domains", "timezone"), site.keys)
        assertEquals("Asia/Colombo", site.getValue("timezone").jsonPrimitive.content)

        val browser = encoded.getValue("browser").jsonObject
        assertTrue(browser.keys.contains("quiet_ms"))
        assertFalse(browser.keys.contains("wait_for"))
    }

    private fun assertFails(text: String, check: (String) -> Boolean) {
        try {
            RecipeJson.format.decodeFromString(Recipe.serializer(), text)
        } catch (error: SerializationException) {
            val message = error.message ?: ""
            assertTrue(message, check(message))
            return
        }
        throw AssertionError("The recipe decoded although it should not: $text")
    }

    private fun minimal(): String = """{
        "site": {"domains": ["example.lk"]},
        "dates": {},
        "words": "en",
        "browser": {},
        "latest": {"fetch": {"url": "https://example.lk/"},
                   "parse": {"as": "html", "items": "article",
                             "url": {"css": "a", "attr": "href"}}},
        "history": {"none": "The older list has no dates"},
        "card": {},
        "article": {}
    }"""
}
