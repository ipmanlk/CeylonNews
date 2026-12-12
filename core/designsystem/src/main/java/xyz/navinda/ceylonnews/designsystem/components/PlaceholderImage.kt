package xyz.navinda.ceylonnews.designsystem.components

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.R

/**
 * The artwork shown when an article has no image. It recreates the current
 * placeholder picture: a grey background, a picture glyph outline and the
 * caption "Image unavailable" in the system font, scaled to cover the space.
 */
@Composable
fun PlaceholderImage(
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    caption: String? = null
) {
    val palette = LocalCnColors.current
    val captionText = caption ?: stringResource(R.string.cn_placeholder_image)
    val measurer = rememberTextMeasurer()
    val captionStyle = TextStyle(
        fontFamily = FontFamily.Default,
        fontSize = 15.sp,
        color = palette.textMuted.copy(alpha = 0.8f)
    )
    Box(
        modifier = modifier
            .semantics {
                if (contentDescription != null) {
                    this.contentDescription = contentDescription
                }
            }
            .drawBehind {
                val scale = maxOf(size.width / 400f, size.height / 260f)
                val left = (size.width - 400f * scale) / 2f
                val top = (size.height - 260f * scale) / 2f
                withTransform({
                    translate(left = left, top = top)
                    scale(scaleX = scale, scaleY = scale, pivot = Offset.Zero)
                }) {
                    drawRect(color = palette.borderLight, size = Size(400f, 260f))
                    val stroke = Stroke(
                        width = 8f,
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round
                    )
                    drawRoundRect(
                        color = palette.textMuted.copy(alpha = 0.55f),
                        topLeft = Offset(150f, 90f),
                        size = Size(100f, 80f),
                        cornerRadius = CornerRadius(10f),
                        style = stroke
                    )
                    drawCircle(
                        color = palette.textMuted.copy(alpha = 0.55f),
                        radius = 8f,
                        center = Offset(180f, 118f)
                    )
                    val mountains = Path().apply {
                        moveTo(150f, 158f)
                        lineTo(178f, 132f)
                        lineTo(196f, 148f)
                        lineTo(216f, 126f)
                        lineTo(250f, 158f)
                    }
                    drawPath(
                        path = mountains,
                        color = palette.textMuted.copy(alpha = 0.55f),
                        style = stroke
                    )
                    val layout = measurer.measure(
                        text = captionText,
                        style = captionStyle,
                        density = Density(1f)
                    )
                    drawText(
                        textLayoutResult = layout,
                        topLeft = Offset(
                            x = (400f - layout.size.width) / 2f,
                            y = 205f - layout.firstBaseline
                        )
                    )
                }
            }
    )
}
