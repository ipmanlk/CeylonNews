package xyz.navinda.ceylonnews.ui.common

import androidx.compose.ui.unit.sp
import org.junit.Assert.assertEquals
import org.junit.Test
import xyz.navinda.ceylonnews.designsystem.tokens.CnFonts
import xyz.navinda.ceylonnews.designsystem.tokens.CnType
import xyz.navinda.ceylonnews.designsystem.tokens.withContentFont

/**
 * The content-font contract: an unset or enabled setting renders the bundled
 * script face for the content language, and only an explicit off falls back
 * to the interface face.
 */
class ContentFontTest {
    @Test
    fun `sinhala and tamil default to their script faces`() {
        assertEquals(CnFonts.Sinhala, contentFont("si", null))
        assertEquals(CnFonts.Tamil, contentFont("ta", null))
    }

    @Test
    fun `an enabled setting keeps the script faces`() {
        assertEquals(CnFonts.Sinhala, contentFont("si", true))
        assertEquals(CnFonts.Tamil, contentFont("ta", true))
        assertEquals(CnFonts.English, contentFont("en", true))
    }

    @Test
    fun `an explicit off falls back to the interface face`() {
        assertEquals(CnFonts.Inter, contentFont("si", false))
        assertEquals(CnFonts.Inter, contentFont("ta", false))
        assertEquals(CnFonts.Inter, contentFont("en", false))
    }

    @Test
    fun `unknown languages use the interface face`() {
        assertEquals(CnFonts.Inter, contentFont("xx", null))
        assertEquals(CnFonts.Inter, contentFont(null, null))
    }

    @Test
    fun `script faces drop letter spacing and latin keeps it`() {
        assertEquals(0.sp, CnType.articleTitle.withContentFont(CnFonts.Sinhala).letterSpacing)
        assertEquals(0.sp, CnType.articleTitle.withContentFont(CnFonts.Tamil).letterSpacing)
        assertEquals(
            CnType.articleTitle.letterSpacing,
            CnType.articleTitle.withContentFont(CnFonts.English).letterSpacing
        )
    }

    @Test
    fun `pairing a token with a face keeps the token's size and weight`() {
        val paired = CnType.articleBodyStyle(21).withContentFont(CnFonts.Sinhala)

        assertEquals(CnType.articleBodyStyle(21).fontSize, paired.fontSize)
        assertEquals(CnType.articleBodyStyle(21).lineHeight, paired.lineHeight)
        assertEquals(CnFonts.Sinhala, paired.fontFamily)
    }
}
