package xyz.navinda.ceylonnews.designsystem.tokens

import androidx.annotation.FontRes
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
 * Android's system fallback already draws Sinhala and Tamil with Noto Sans, so
 * the script faces are different families: Yaldevi for Sinhala and Catamaran
 * for Tamil. Bundling Noto again would make the setting change nothing.
 */
object CnFonts {
    val Inter = variable(R.font.inter_variable)

    val Sinhala = variable(R.font.yaldevi_variable, heaviest = 700)

    val Tamil = variable(R.font.catamaran_variable)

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
     * Instantiates a variable file once per weight the type tokens use. A bare
     * variable entry always renders its default instance, so without this
     * every weight reads the same and bolder tokens change nothing on screen.
     * Weights past [heaviest], the end of the file's own range, draw at it.
     */
    private fun variable(@FontRes file: Int, heaviest: Int = 900): FontFamily = FontFamily(
        WEIGHTS.map { weight ->
            Font(
                file,
                weight,
                FontStyle.Normal,
                variationSettings = FontVariation.Settings(
                    FontVariation.weight(weight.weight.coerceAtMost(heaviest))
                )
            )
        }
    )
}

private val WEIGHTS = listOf(
    FontWeight.W400,
    FontWeight.W500,
    FontWeight.W600,
    FontWeight.W700,
    FontWeight.W800,
    FontWeight.W900
)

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
