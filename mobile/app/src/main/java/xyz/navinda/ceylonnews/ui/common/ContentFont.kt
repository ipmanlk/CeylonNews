package xyz.navinda.ceylonnews.ui.common

import androidx.compose.ui.text.font.FontFamily
import xyz.navinda.ceylonnews.designsystem.tokens.CnFonts

/**
 * The family body and headline text renders in. An unset or enabled script
 * setting uses the bundled face for the content language; only an explicit
 * off falls back to the interface face, so stored choices survive.
 */
fun contentFont(languageCode: String?, customFont: Boolean?): FontFamily =
    if (customFont == false) CnFonts.Inter else CnFonts.forLanguage(languageCode)
