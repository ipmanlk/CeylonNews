package xyz.navinda.ceylonnews.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.tokens.CnSpacing

/**
 * The scroll fraction of a column: zero while there is nothing to scroll,
 * otherwise the travelled share clamped to full.
 */
fun progressFraction(value: Int, max: Int): Float {
    if (max <= 0) return 0f
    return (value.toFloat() / max).coerceIn(0f, 1f)
}

/** The edge from which the bar grows in the active layout direction. */
internal fun progressTransformOrigin(layoutDirection: LayoutDirection): TransformOrigin =
    TransformOrigin(
        pivotFractionX = if (layoutDirection == LayoutDirection.Rtl) 1f else 0f,
        pivotFractionY = 0.5f
    )

/**
 * The thin accent bar pinned to the top of the article. It stays hidden until
 * the reader starts scrolling, fills from the start edge, and reports its
 * range so screen readers announce the reading position.
 */
@Composable
fun ReadingProgressBar(progress: Float, modifier: Modifier = Modifier) {
    if (progress <= 0f) return
    ReadingProgressBar(progress = { progress }, modifier = modifier)
}

/**
 * The same bar with the progress read in the draw phase, so scrolling does not
 * recompose the screen that hosts it.
 */
@Composable
fun ReadingProgressBar(progress: () -> Float, modifier: Modifier = Modifier) {
    val origin = progressTransformOrigin(LocalLayoutDirection.current)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(CnSpacing.xs)
            .graphicsLayer {
                scaleX = progress().coerceIn(0f, 1f)
                transformOrigin = origin
            }
            .background(LocalCnColors.current.accent)
            .semantics {
                progressBarRangeInfo = ProgressBarRangeInfo(
                    current = progress().coerceIn(0f, 1f),
                    range = 0f..1f
                )
            }
            .testTag("readingProgress")
    )
}
