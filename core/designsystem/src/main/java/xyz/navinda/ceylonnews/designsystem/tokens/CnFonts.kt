package xyz.navinda.ceylonnews.designsystem.tokens

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import xyz.navinda.ceylonnews.designsystem.R

/**
 * The bundled faces. Inter is the interface face; the other three are the
 * script-font faces, one per content language, chosen by that setting rather
 * than by the language of an individual article.
 *
 * The Sinhala face is Noto Sans Sinhala, the family Android's system fallback
 * renders with, so complex Sinhala shaping behaves the same on and off the
 * setting. Tamil uses Noto Sans Tamil for the same reason.
 */
object CnFonts {
    val Inter = variableInter()

    val Sinhala = FontFamily(
        Font(R.font.noto_sans_sinhala, FontWeight.W400),
        Font(R.font.noto_sans_sinhala_bold, FontWeight.W700)
    )

    val Tamil = FontFamily(Font(R.font.noto_sans_tamil))

    /**
     * The family content text renders in. Only an explicit script-font choice
     * switches away from the interface face, whose Sinhala and Tamil glyphs
     * come from the system fallback.
     */
    fun forLanguage(languageCode: String?, customFont: Boolean): FontFamily {
        if (!customFont) return Inter
        return when (languageCode) {
            "si" -> Sinhala
            "ta" -> Tamil
            else -> Inter
        }
    }

    /**
     * Instantiates the variable Inter file once per weight the type tokens
     * use. A bare variable entry always renders its default instance, so
     * without this every weight reads the same and bolder tokens change
     * nothing on screen.
     */
    private fun variableInter(): FontFamily = FontFamily(
        interAt(FontWeight.W400),
        interAt(FontWeight.W500),
        interAt(FontWeight.W600),
        interAt(FontWeight.W700),
        interAt(FontWeight.W800),
        interAt(FontWeight.W900)
    )

    private fun interAt(weight: FontWeight): Font = Font(
        R.font.inter_variable,
        weight,
        FontStyle.Normal,
        variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight))
    )
}

/**
 * How content-language text renders: the family, and whether the language's
 * script needs letter tracking dropped. The two travel together so a card
 * title and the article body can never disagree about either.
 */
@Immutable
data class CnContentText(val family: FontFamily, val script: Boolean) {
    companion object {
        /** The interface face with no script rules, for unset content. */
        val Default = CnContentText(CnFonts.Inter, script = false)

        /** Resolves both values from the content language and the setting. */
        fun of(languageCode: String?, customFont: Boolean) = CnContentText(
            family = CnFonts.forLanguage(languageCode, customFont),
            script = languageCode == "si" || languageCode == "ta"
        )
    }
}

/** The content-language text rules the shell resolved for the whole app. */
val LocalCnContentText = staticCompositionLocalOf { CnContentText.Default }

/**
 * The type token for content text, paired with the [content] rules that render
 * it. Letter spacing breaks the shaping of complex scripts — stacked conjuncts
 * split into separate glyphs and vowel signs detach from their consonants — so
 * script content drops the tracking the tokens carry for Latin text, whichever
 * family ends up drawing the glyphs.
 */
fun TextStyle.withContentFont(content: CnContentText): TextStyle {
    val headline = fontSize >= 18.sp && (fontWeight?.weight ?: 0) >= 600
    val leading = if (
        content.script &&
        headline &&
        lineHeight != TextUnit.Unspecified
    ) {
        lineHeight * 1.15f
    } else {
        lineHeight
    }
    return copy(
        fontFamily = content.family,
        lineHeight = leading,
        letterSpacing = if (content.script) 0.sp else letterSpacing
    )
}

/**
 * Reports whether the text uses a script whose shaping letter tracking breaks.
 * Sinhala and Tamil build conjuncts and vowel signs from joining marks, and
 * tracking inserted between those marks detaches them — so text carrying
 * either script renders without tracking, whichever token styles it.
 */
fun CharSequence?.usesShapedScript(): Boolean {
    if (this == null) return false
    for (char in this) {
        if (char in '\u0D80'..'\u0DFF' || char in '\u0B80'..'\u0BFF') return true
    }
    return false
}

/**
 * The style for [text]: a token carrying tracking drops it when the text is
 * script text, because the marks that shape Sinhala and Tamil detach when
 * tracking sits between them.
 */
fun TextStyle.withoutScriptTracking(text: CharSequence): TextStyle =
    if (text.usesShapedScript()) copy(letterSpacing = 0.sp) else this
