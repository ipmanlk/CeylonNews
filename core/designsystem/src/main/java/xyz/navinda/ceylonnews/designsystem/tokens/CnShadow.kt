package xyz.navinda.ceylonnews.designsystem.tokens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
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
 * Draws a soft shadow behind the element, following [shape]. The framework's
 * drop shadow caches the blurred shape by size, shape and colour, so a card
 * scrolling through the feed reuses one shadow instead of rasterising a blur on
 * every frame. The stylesheet's blur, drop and strength map directly onto the
 * shadow parameters, which keeps the design equal to the previous custom draw.
 */
@Composable
fun Modifier.cnShadow(
    shadow: CnShadow,
    shape: Shape,
    dark: Boolean = LocalCnColors.current.isDark
): Modifier {
    val alpha = if (dark) shadow.alphaDark else shadow.alphaLight
    return dropShadow(
        shape = shape,
        shadow = Shadow(
            radius = shadow.blur,
            spread = 0.dp,
            offset = DpOffset(x = 0.dp, y = shadow.dy),
            color = Color.Black.copy(alpha = alpha)
        )
    )
}
