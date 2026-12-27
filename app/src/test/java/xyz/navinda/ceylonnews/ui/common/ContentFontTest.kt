package xyz.navinda.ceylonnews.ui.common

import androidx.compose.ui.unit.sp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.designsystem.tokens.CnContentText
import xyz.navinda.ceylonnews.designsystem.tokens.CnFonts
import xyz.navinda.ceylonnews.designsystem.tokens.CnType
import xyz.navinda.ceylonnews.designsystem.tokens.withContentFont
import xyz.navinda.ceylonnews.designsystem.tokens.withoutScriptTracking

/**
 * The content text contract: the script-font setting starts off and renders
 * through the interface face and the system's own shaping; an explicit on
 * switches to the bundled script face. Either way, script content drops the
 * letter tracking that would split its shaping.
 */
class ContentFontTest {
    @Test
    fun `the script font starts off and uses the interface face`() {
        assertEquals(CnFonts.Inter, CnContentText.of("si", customFont = false).family)
        assertEquals(CnFonts.Inter, CnContentText.of("ta", customFont = false).family)
        assertEquals(CnFonts.Inter, CnContentText.of("en", customFont = false).family)
    }

    @Test
    fun `an enabled setting uses the bundled face for the language`() {
        assertEquals(CnFonts.Sinhala, CnContentText.of("si", customFont = true).family)
        assertEquals(CnFonts.Tamil, CnContentText.of("ta", customFont = true).family)
        assertEquals(CnFonts.Inter, CnContentText.of("en", customFont = true).family)
    }

    @Test
    fun `unknown languages use the interface face even when enabled`() {
        assertEquals(CnFonts.Inter, CnContentText.of("xx", customFont = true).family)
        assertEquals(CnFonts.Inter, CnContentText.of(null, customFont = true).family)
        assertFalse(CnContentText.of(null, customFont = true).script)
    }

    @Test
    fun `sinhala and tamil content is script content`() {
        assertTrue(CnContentText.of("si", customFont = false).script)
        assertTrue(CnContentText.of("ta", customFont = false).script)
        assertFalse(CnContentText.of("en", customFont = false).script)
    }

    @Test
    fun `script content drops letter spacing and latin keeps it`() {
        assertEquals(
            0.sp,
            CnType.articleTitle.withContentFont(
                CnContentText.of("si", customFont = false)
            ).letterSpacing
        )
        assertEquals(
            0.sp,
            CnType.articleTitle.withContentFont(
                CnContentText.of("si", customFont = true)
            ).letterSpacing
        )
        assertEquals(
            CnType.articleTitle.letterSpacing,
            CnType.articleTitle.withContentFont(
                CnContentText.of("en", customFont = false)
            ).letterSpacing
        )
    }

    @Test
    fun `script headlines gain leading without changing the token size`() {
        val paired = CnType.articleTitle.withContentFont(
            CnContentText.of("si", customFont = false)
        )

        assertTrue(paired.lineHeight > CnType.articleTitle.lineHeight)
        assertEquals(CnType.articleTitle.fontSize, paired.fontSize)
    }

    @Test
    fun `pairing a token with content keeps the token's size and weight`() {
        val content = CnContentText.of("si", customFont = true)
        val paired = CnType.articleBodyStyle(21).withContentFont(content)

        assertEquals(CnType.articleBodyStyle(21).fontSize, paired.fontSize)
        assertEquals(CnType.articleBodyStyle(21).lineHeight, paired.lineHeight)
        assertEquals(CnType.articleBodyStyle(21).fontWeight, paired.fontWeight)
        assertEquals(CnFonts.Sinhala, paired.fontFamily)
    }

    @Test
    fun `chrome text carrying sinhala or tamil drops tracking`() {
        val tracked = CnType.sectionTitle
        assertEquals(0.sp, tracked.withoutScriptTracking("ආශ්‍රිත පුවත්").letterSpacing)
        assertEquals(0.sp, tracked.withoutScriptTracking("செய்திகள்").letterSpacing)
        assertEquals(
            tracked.letterSpacing,
            tracked.withoutScriptTracking("More stories").letterSpacing
        )
    }
}
