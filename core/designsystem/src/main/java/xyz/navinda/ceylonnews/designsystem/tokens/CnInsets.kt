package xyz.navinda.ceylonnews.designsystem.tokens

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The system insets every screen offsets from. The app draws edge to edge, so a
 * full-bleed surface reads these values to keep its content clear of the status
 * bar and the gesture bar. Tests provide zeros so layout can be compared
 * without a device.
 */
@Immutable
data class CnInsets(
    val statusBarTop: Dp = 0.dp,
    val navigationBarBottom: Dp = 0.dp,
    /** True while the destinations sit in the side rail rather than the bar. */
    val railNavigation: Boolean = false
) {
    /** Where the article's floating buttons sit, below the status bar. */
    val articleButtonTop: Dp get() = statusBarTop + CnSpacing.xl

    /** The horizontal offset of the article's floating buttons. */
    val articleButtonSide: Dp get() = CnSpacing.containerPadding

    /** The bottom padding the bottom bar keeps above the gesture bar. */
    val navBottomPadding: Dp get() = maxOf(CnSpacing.navBottomPaddingMin, navigationBarBottom)

    /** Where the article's listen control sits above the gesture bar. */
    val articleControlBottom: Dp get() = CnSpacing.lg + navigationBarBottom

    /** The distance a toast or banner keeps from the bottom edge. */
    val feedbackBottom: Dp
        get() = if (railNavigation) {
            CnSpacing.lg + navigationBarBottom
        } else {
            CnSpacing.navHeight + CnSpacing.lg + navigationBarBottom
        }

    /**
     * The bottom space a scrolling page leaves for the bar, including the
     * gesture inset, so the last row is never hidden behind it. A page beside
     * the rail has no bar to clear and only keeps its own breathing room.
     */
    val bodyBottom: Dp
        get() = if (railNavigation) {
            CnSpacing.xl + navigationBarBottom
        } else {
            CnSpacing.bodyBottomPadding + navigationBarBottom
        }
}

/** The insets in force for the current screen. Defaults to zero for previews and tests. */
val LocalCnInsets = staticCompositionLocalOf { CnInsets() }

/** Reads the real system insets, for the app shell to provide through [LocalCnInsets]. */
@Composable
fun cnSystemInsets(): CnInsets {
    val statusBar = WindowInsets.statusBars.asPaddingValues()
    val navigationBar = WindowInsets.navigationBars.asPaddingValues()
    return CnInsets(
        statusBarTop = statusBar.calculateTopPadding(),
        navigationBarBottom = navigationBar.calculateBottomPadding()
    )
}
