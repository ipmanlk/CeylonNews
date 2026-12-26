package xyz.navinda.ceylonnews.ingest.engine.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TextTest {
    @Test
    fun `normalize decodes entities and collapses whitespace`() {
        assertEquals("Fish & chips <today>", Text.normalize("Fish &amp; chips &lt;today&gt;"))
        assertEquals("a b c", Text.normalize("  a \n\t b\u00A0c  "))
        assertEquals("SriLanka", Text.normalize("Sri\u200BLanka\uFEFF"))
        assertEquals("", Text.normalize("   "))
    }

    @Test
    fun `normalize keeps sinhala joiners`() {
        val withJoiner = "ප\u0DCA\u200Dර ශ\u0DCA\u200Dරී"
        val withNonJoiner = "ක\u0DCA\u200Cෂ"
        assertEquals(withJoiner, Text.normalize(withJoiner))
        assertEquals(withNonJoiner, Text.normalize(withNonJoiner))
    }

    @Test
    fun `excerpt prefers a sentence boundary`() {
        assertEquals("A short line.", Text.excerpt("A short line.", 200))
        assertEquals(
            "First sentence here.",
            Text.excerpt("First sentence here. Second sentence follows.", 25)
        )
        assertEquals("one two three", Text.excerpt("one two three four five six", 14))
        assertEquals("abcdefghij", Text.excerpt("abcdefghijklmnopqrstuvwxyz", 10))
    }

    @Test
    fun `excerpt never returns more than the limit`() {
        val got = Text.excerpt("word word word word word", 4)
        assertTrue(got.isNotEmpty())
        assertTrue(got.codePointCount(0, got.length) <= 4)
    }

    @Test
    fun `hard cut stays inside a cluster`() {
        val body = "ක\u0DCAෂ".repeat(250)
        val got = Text.excerpt(body, 200)
        assertTrue(got.isNotEmpty())
        assertTrue(body.startsWith(got))
        val last = got.codePointBefore(got.length)
        assertFalse(Text.joinsPreviousCluster(last))
    }

    @Test
    fun `cluster cut backs up to a boundary`() {
        assertEquals("අයිතිය", cutString("අයිතිය"))
        assertEquals("ක", cutString("ක\u0DCA"))
        assertEquals("ප", cutString("ප\u0DCA\u200D"))
        assertEquals("ප\u0DCA\u200Dර", cutString("ප\u0DCA\u200Dර"))
        assertEquals("ක", cutString("කා"))
    }

    @Test
    fun `language detection reads the dominant script`() {
        val sinhala = "ශ්‍රී ලංකාවේ කාලගුණය අද වැසි සහිත වේ. කාලගුණ දෙපාර්තමේන්තුව පවසයි."
        val tamil = "இலங்கையில் இன்று மழை பெய்யும். வானிலை திணைக்களம் தெரிவித்துள்ளது."
        val english = "Heavy rain is expected across the island today, the department said."

        assertEquals("si", LanguageDetector.detect(sinhala, sinhala, "si").language)
        assertEquals(
            LanguageDetector.SOURCE_DETECTED,
            LanguageDetector.detect(sinhala, sinhala, "si").source
        )
        assertEquals("si", LanguageDetector.detect(sinhala, sinhala, "en").language)
        assertEquals(
            LanguageDetector.SOURCE_MISMATCH,
            LanguageDetector.detect(sinhala, sinhala, "en").source
        )
        assertEquals("en", LanguageDetector.detect(english, english, "si").language)
        assertEquals("ta", LanguageDetector.detect(tamil, tamil, "en").language)
        assertEquals("si", LanguageDetector.detect("", "", "si").language)
        assertEquals(LanguageDetector.SOURCE_CONFIG, LanguageDetector.detect("", "", "si").source)
        assertEquals("en", LanguageDetector.detect("", "ශ த", "en").language)
        assertEquals(
            LanguageDetector.SOURCE_CONFIG,
            LanguageDetector.detect("", "ශ த", "en").source
        )
    }

    @Test
    fun `sentence terminator is detected`() {
        assertTrue(Text.hasSentenceTerminator("This is prose."))
        assertFalse(Text.hasSentenceTerminator("no terminator here"))
    }

    @Test
    fun `link density separates prose from a link farm`() {
        val prose = "<p>This is a long sentence with many words and " +
            "almost no anchors inside it at all.</p>"
        val linkFarm = "<p><a href=\"https://example.com/a\">buy now</a> " +
            "<a href=\"https://example.com/b\">click here</a></p>"
        assertTrue(Text.linkDensity(prose) < 0.1)
        assertTrue(Text.linkDensity(linkFarm) > 0.9)
        assertEquals(1.0, Text.linkDensity(""), 0.0)
    }

    private fun cutString(value: String): String {
        val runes = value.codePoints().toArray()
        return String(runes, 0, Text.clusterCut(runes))
    }
}
