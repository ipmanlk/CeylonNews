package xyz.navinda.ceylonnews.ui.article

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import xyz.navinda.ceylonnews.data.model.Mark
import xyz.navinda.ceylonnews.data.model.Span
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.tokens.CnPalette

/**
 * Turns inline spans into styled text. Every mark the converter can emit maps to
 * one span style; links carry their address so a tap opens it externally.
 */
@Composable
fun articleAnnotatedString(spans: List<Span>): AnnotatedString {
    val palette = LocalCnColors.current
    return remember(spans, palette) { buildSpans(spans, palette) }
}

private fun buildSpans(spans: List<Span>, palette: CnPalette): AnnotatedString =
    buildAnnotatedString {
        spans.forEach { span ->
            val style = spanStyle(span.marks, palette)
            val link = span.href
            if (link != null) {
                withLink(
                    LinkAnnotation.Url(
                        url = link,
                        styles = TextLinkStyles(
                            style = style.copy(color = palette.accent),
                            pressedStyle = style.copy(
                                color = palette.accent,
                                textDecoration = TextDecoration.Underline
                            )
                        )
                    )
                ) {
                    append(span.text)
                }
            } else {
                withStyle(style) { append(span.text) }
            }
        }
    }

private fun spanStyle(marks: Set<Mark>, palette: CnPalette): SpanStyle {
    var style = SpanStyle()
    if (Mark.Bold in marks) {
        style = style.copy(fontWeight = FontWeight.W700, color = palette.textMain)
    }
    if (Mark.Italic in marks) {
        style = style.copy(fontStyle = FontStyle.Italic)
    }
    if (Mark.Underline in marks) {
        style = style.copy(textDecoration = TextDecoration.Underline)
    }
    if (Mark.Strikethrough in marks) {
        style = style.copy(textDecoration = TextDecoration.LineThrough)
    }
    if (Mark.Code in marks) {
        style = style.copy(fontFamily = FontFamily.Monospace, background = palette.cardHover)
    }
    if (Mark.Superscript in marks) {
        style = style.copy(baselineShift = BaselineShift.Superscript)
    }
    if (Mark.Subscript in marks) {
        style = style.copy(baselineShift = BaselineShift.Subscript)
    }
    return style
}
