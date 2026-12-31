package xyz.navinda.ceylonnews.designsystem.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.ExperimentalHazeApi
import dev.chrisbanes.haze.HazeInputScale
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.hazeSource
import xyz.navinda.ceylonnews.designsystem.LocalCnBlurEnabled
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.LocalCnHazeState

/** Which edge of a glass surface carries its hairline border. */
enum class CnGlassEdge {
    /** No border. */
    None,

    /** A border along the top edge, for the bottom bar. */
    Top,

    /** A border along the bottom edge, for a screen header. */
    Bottom,

    /** A border along the trailing edge, for a navigation rail. */
    End
}

/**
 * A translucent surface that can blur what is behind it. When the caller
 * supplies a [HazeState] and blur is available, the surface blurs the content
 * that opted in with `hazeSource` and lays the translucent colour over the
 * result as a tint, which is how the stylesheet stacks `backdrop-filter` under
 * a background colour; otherwise it paints the flat translucent colour, which
 * is the fallback below API 31.
 */
@OptIn(ExperimentalHazeApi::class)
@Composable
fun CnGlassSurface(
    modifier: Modifier = Modifier,
    hazeState: HazeState? = LocalCnHazeState.current,
    edge: CnGlassEdge = CnGlassEdge.None,
    shape: Shape = RectangleShape,
    blurRadius: Dp = 20.dp,
    opaque: Boolean = false,
    content: @Composable BoxScope.() -> Unit = {}
) {
    val palette = LocalCnColors.current
    val blurEnabled = LocalCnBlurEnabled.current
    val surface = if (!opaque && blurEnabled && hazeState != null) {
        Modifier.hazeEffect(
            state = hazeState,
            style = HazeStyle(
                backgroundColor = Color.Transparent,
                tints = listOf(
                    HazeTint(color = palette.glassBackground, blendMode = BlendMode.SrcOver)
                ),
                blurRadius = blurRadius
            )
        ) {
            // The bar is translucent enough that half-resolution samples are
            // invisible, while the blur pass covers a quarter of the pixels.
            inputScale = HazeInputScale.Fixed(0.5f)
        }
    } else {
        // Without backdrop blur, or when a bar must stay readable over moving
        // content, the fallback is the opaque page colour.
        Modifier.background(palette.background, shape)
    }
    Box(
        modifier = modifier
            .then(surface)
            .glassEdge(edge = edge, color = palette.glassBorder)
            .then(if (shape == RectangleShape) Modifier else Modifier.clip(shape)),
        content = content
    )
}

private fun Modifier.glassEdge(edge: CnGlassEdge, color: Color): Modifier =
    when (edge) {
        CnGlassEdge.None -> this

        CnGlassEdge.Top -> drawBehind {
            drawLine(
                color = color,
                start = Offset(0f, 0f),
                end = Offset(size.width, 0f),
                strokeWidth = 1.dp.toPx()
            )
        }

        CnGlassEdge.Bottom -> drawBehind {
            drawLine(
                color = color,
                start = Offset(0f, size.height),
                end = Offset(size.width, size.height),
                strokeWidth = 1.dp.toPx()
            )
        }

        CnGlassEdge.End -> drawBehind {
            drawLine(
                color = color,
                start = Offset(size.width, 0f),
                end = Offset(size.width, size.height),
                strokeWidth = 1.dp.toPx()
            )
        }
    }

/**
 * Marks the content behind a glass surface so the surface can blur it. The
 * extension is a no-op when blur is unavailable, so a preview or a device
 * without blur renders exactly the flat layout.
 */
@Composable
fun Modifier.cnHazeSource(): Modifier {
    val state = LocalCnHazeState.current
    val enabled = LocalCnBlurEnabled.current
    return if (enabled && state != null) hazeSource(state) else this
}
