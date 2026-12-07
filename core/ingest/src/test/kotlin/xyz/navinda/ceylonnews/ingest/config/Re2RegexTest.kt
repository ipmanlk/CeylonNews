package xyz.navinda.ceylonnews.ingest.config

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Re2RegexTest {
    @Test
    fun `named groups and Unicode property shorthands translate`() {
        val regex = Re2Regex.compile("(?P<word>\\pL+)")
        val match = regex.find("Headline")

        assertEquals("(?<word>\\p{L}+)", Re2Regex.translate("(?P<word>\\pL+)"))
        assertEquals("Headline", match?.groups?.get("word")?.value)
        assertTrue(regex.containsMatchIn("සිංහල"))
    }

    @Test
    fun `POSIX character classes work inside character sets`() {
        val regex = Re2Regex.compile("^[[:alpha:]]+$", setOf(RegexOption.IGNORE_CASE))

        assertEquals("^[\\p{Alpha}]+$", Re2Regex.translate("^[[:alpha:]]+$"))
        assertTrue(regex.matches("News"))
        assertFalse(regex.matches("News2"))
    }

    @Test
    fun `invalid RE2 source patterns fail validation`() {
        val error = runCatching { Re2Regex.validate("(?P<missing>") }.exceptionOrNull()
        assertTrue(error is IllegalArgumentException)
    }
}
