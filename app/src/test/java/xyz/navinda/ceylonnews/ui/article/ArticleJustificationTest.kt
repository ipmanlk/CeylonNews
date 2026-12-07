package xyz.navinda.ceylonnews.ui.article

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The prose contract: every body paragraph justifies with full hyphenation and
 * whole-paragraph breaking, and carries the article language so the platform
 * picks the matching hyphenation rules. Layout itself belongs to the platform;
 * this pins what the app requests.
 */
class ArticleJustificationTest {
    @Test
    fun `english prose justifies with full hyphenation`() {
        assertProse("en")
    }

    @Test
    fun `sinhala prose justifies with full hyphenation`() {
        assertProse("si")
    }

    @Test
    fun `tamil prose justifies with full hyphenation`() {
        assertProse("ta")
    }

    private fun assertProse(language: String) {
        val style = TextStyle(fontSize = 18.sp).justified(language)
        assertEquals(TextAlign.Justify, style.textAlign)
        assertEquals(Hyphens.Auto, style.hyphens)
        assertEquals(LineBreak.Strategy.HighQuality, style.lineBreak.strategy)
        assertEquals(LineBreak.Strictness.Default, style.lineBreak.strictness)
        assertEquals(LineBreak.WordBreak.Default, style.lineBreak.wordBreak)
        assertEquals(language, style.localeList?.get(0)?.language)
    }
}
