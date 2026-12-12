package xyz.navinda.ceylonnews.ui.article

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The prose contract: body text stays start-aligned, uses the article language
 * for shaping and line breaking, and requests hyphenation only where the script
 * supports it. Layout itself belongs to the platform; this pins the request.
 */
class ArticleJustificationTest {
    @Test
    fun `english prose starts aligned with hyphenation`() {
        assertProse("en", Hyphens.Auto)
    }

    @Test
    fun `sinhala prose starts aligned without hyphenation`() {
        assertProse("si", Hyphens.None)
    }

    @Test
    fun `tamil prose starts aligned with hyphenation`() {
        assertProse("ta", Hyphens.Auto)
    }

    private fun assertProse(language: String, hyphens: Hyphens) {
        val style = TextStyle(fontSize = 18.sp).readingProse(language)
        assertEquals(TextAlign.Start, style.textAlign)
        assertEquals(hyphens, style.hyphens)
        assertEquals(LineBreak.Strategy.HighQuality, style.lineBreak.strategy)
        assertEquals(LineBreak.Strictness.Default, style.lineBreak.strictness)
        assertEquals(LineBreak.WordBreak.Default, style.lineBreak.wordBreak)
        assertEquals(language, style.localeList?.get(0)?.language)
    }
}
