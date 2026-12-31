package xyz.navinda.ceylonnews.designsystem.components

import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.tokens.CnType
import xyz.navinda.ceylonnews.designsystem.tokens.withoutScriptTracking

/**
 * The single text primitive. It takes a type token and colours it from the
 * active palette unless the caller names a colour, so copy follows the theme.
 * Headings opt into heading semantics for screen-reader navigation.
 */
@Composable
fun CnText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = CnType.body,
    color: Color = LocalCnColors.current.textMain,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
    textAlign: TextAlign? = null,
    heading: Boolean = false,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null
) {
    BasicText(
        text = text,
        modifier = if (heading) modifier.semantics { heading() } else modifier,
        style = style.withoutScriptTracking(text).copy(
            color = color,
            textAlign =
                textAlign ?: style.textAlign
        ),
        maxLines = maxLines,
        overflow = overflow,
        onTextLayout = onTextLayout
    )
}

/**
 * The same primitive for text that carries inline marks, so bold and links keep
 * their spans while the caller still controls the type token and colour.
 */
@Composable
fun CnText(
    text: AnnotatedString,
    modifier: Modifier = Modifier,
    style: TextStyle = CnType.body,
    color: Color = LocalCnColors.current.textMain,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
    textAlign: TextAlign? = null,
    heading: Boolean = false,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null
) {
    BasicText(
        text = text,
        modifier = if (heading) modifier.semantics { heading() } else modifier,
        style = style.withoutScriptTracking(text).copy(
            color = color,
            textAlign =
                textAlign ?: style.textAlign
        ),
        maxLines = maxLines,
        overflow = overflow,
        onTextLayout = onTextLayout
    )
}
