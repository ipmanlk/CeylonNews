package xyz.navinda.ceylonnews.designsystem.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Shape
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.tokens.CnMotion
import xyz.navinda.ceylonnews.designsystem.tokens.CnShape

/**
 * Paints an animated shimmer inside [shape], sweeping a lighter band across a
 * fill that alternates between the two border colours. The sweep takes
 * [CnMotion.skeletonShimmerMs] and repeats while the content loads.
 */
@Composable
fun Modifier.cnShimmer(shape: Shape = CnShape.sm): Modifier {
    val palette = LocalCnColors.current
    val transition = rememberInfiniteTransition(label = "skeleton")
    val progress by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(CnMotion.skeletonShimmerMs, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "sweep"
    )
    val colors = listOf(palette.borderLight, palette.border, palette.borderLight)
    return this
        .clip(shape)
        .drawBehind {
            val travel = size.width * 2f
            val startX = -size.width + travel * progress
            drawRect(
                brush = Brush.linearGradient(
                    colors = colors,
                    start = Offset(startX, 0f),
                    end = Offset(startX + size.width, 0f)
                )
            )
        }
}

/** A shimmering block, used for the bars and images in a loading screen. */
@Composable
fun CnSkeletonBox(
    modifier: Modifier = Modifier,
    shape: Shape = CnShape.sm
) {
    Box(modifier = modifier.cnShimmer(shape))
}
