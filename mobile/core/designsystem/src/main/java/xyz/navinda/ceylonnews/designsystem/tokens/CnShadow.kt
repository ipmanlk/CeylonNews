package xyz.navinda.ceylonnews.designsystem.tokens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import xyz.navinda.ceylonnews.designsystem.LocalCnColors

/**
 * One soft shadow: how far it blurs, how far it drops, and its strength in each
 * theme. The values describe the stylesheet's box shadows rather than Android
 * elevation, which draws darker and tighter.
 */
@Immutable
data class CnShadow(val blur: Dp, val dy: Dp, val alphaLight: Float, val alphaDark: Float)

/** The shadow steps the app draws with. */
object CnShadows {
    /** The search box and an idle standard card. */
    val xs = CnShadow(blur = 2.dp, dy = 1.dp, alphaLight = 0.04f, alphaDark = 0.20f)

    /** Cards, the switch thumb and a scrolled header. */
    val sm = CnShadow(blur = 4.dp, dy = 2.dp, alphaLight = 0.06f, alphaDark = 0.30f)

    /** A hovered card, floating buttons and the offline banner. */
    val md = CnShadow(blur = 12.dp, dy = 4.dp, alphaLight = 0.08f, alphaDark = 0.40f)

    /** Dialogs. */
    val lg = CnShadow(blur = 24.dp, dy = 8.dp, alphaLight = 0.12f, alphaDark = 0.50f)
}

/**
 * Paints a soft shadow behind the element, following [shape]. Compose's own
 * elevation uses Android's rendering, which is darker and drops differently, so
 * this draws the shadow directly with a blurred shape. The shadow is built once
 * and reused until the element changes size, which keeps scrolling cheap.
 *
 * The shape itself is drawn in the shadow colour first; the element's own
 * background is painted over it, leaving only the blurred edge showing.
 */
@Composable
fun Modifier.cnShadow(
    shadow: CnShadow,
    shape: Shape,
    dark: Boolean = LocalCnColors.current.isDark
): Modifier {
    val alpha = if (dark) shadow.alphaDark else shadow.alphaLight
    return drawWithCache {
        val path = Path().apply {
            addOutline(shape.createOutline(size, layoutDirection, this@drawWithCache))
        }
        val paint = android.graphics.Paint().apply {
            isAntiAlias = true
            color = android.graphics.Color.BLACK
            val shadowColour = android.graphics.Color.argb(
                (alpha * 255).toInt(),
                0,
                0,
                0
            )
            setShadowLayer(shadow.blur.toPx(), 0f, shadow.dy.toPx(), shadowColour)
        }
        onDrawBehind {
            drawIntoCanvas { canvas ->
                canvas.nativeCanvas.drawPath(path.asAndroidPath(), paint)
            }
        }
    }
}
