package xyz.navinda.ceylonnews.designsystem.tokens

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import xyz.navinda.ceylonnews.designsystem.R

/**
 * The bundled faces. Inter is the interface face; the other three are the
 * custom-font faces, one per content language, chosen by that setting rather
 * than by the language of an individual article.
 *
 * The Sinhala face is the stylesheet's Malithi Web. The stylesheet also points
 * Tamil at a copy of it, which holds no Tamil glyphs and leans on the system
 * fallback, so Tamil uses Noto Sans Tamil instead.
 */
object CnFonts {
    val Inter = variableInter()

    val English = FontFamily(Font(R.font.open_sans_regular))

    val Sinhala = FontFamily(Font(R.font.malithi_web))

    val Tamil = FontFamily(Font(R.font.noto_sans_tamil))

    fun forLanguage(languageCode: String?): FontFamily = when (languageCode) {
        "si" -> Sinhala
        "ta" -> Tamil
        "en" -> English
        else -> Inter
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
 * The family the custom-font setting resolves to for the current content
 * language, and [CnFonts.Inter] while the setting is off. Headlines read it, so
 * one switch reaches every card title and the article itself.
 */
val LocalCnContentFont = staticCompositionLocalOf { CnFonts.Inter }

/**
 * The type token for content text, paired with the [family] that renders it.
 * Letter spacing breaks the shaping of the script faces — stacked conjuncts
 * split into separate glyphs and vowel signs detach from their consonants —
 * so the Sinhala and Tamil faces drop the tracking the tokens carry for
 * Latin text.
 */
fun TextStyle.withContentFont(family: FontFamily): TextStyle = copy(
    fontFamily = family,
    letterSpacing = if (family == CnFonts.Sinhala || family == CnFonts.Tamil) {
        0.sp
    } else {
        letterSpacing
    }
)
