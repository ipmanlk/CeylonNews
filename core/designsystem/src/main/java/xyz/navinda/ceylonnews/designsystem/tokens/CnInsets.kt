package xyz.navinda.ceylonnews.designsystem.tokens

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/**
 * The system insets every screen offsets from. The app draws edge to edge, so a
 * full-bleed surface reads these values to keep its content clear of the status
 * bar, the gesture bar and any side navigation bar or cutout. Tests provide
 * zeros so layout can be compared without a device.
 */
@Immutable
data class CnInsets(
    val statusBarTop: Dp = 0.dp,
    val navigationBarBottom: Dp = 0.dp,
    val safeStart: Dp = 0.dp,
    val safeEnd: Dp = 0.dp,
    val imeBottom: Dp = 0.dp,
    /** True while the destinations sit in the side rail rather than the bar. */
    val railNavigation: Boolean = false
) {
    /** Where the article's floating buttons sit, below the status bar. */
    val articleButtonTop: Dp get() = statusBarTop + CnSpacing.xl

    /** The horizontal offset of the article's floating buttons. */
    val articleButtonSide: Dp
        get() = maxOf(CnSpacing.containerPadding, safeStart, safeEnd)

    /** The bottom padding the bottom bar keeps above the gesture bar. */
    val navBottomPadding: Dp get() = maxOf(CnSpacing.navBottomPaddingMin, navigationBarBottom)

    /** The height the bottom bar occupies above the window edge. */
    val navBarHeight: Dp get() = CnSpacing.navHeight + navBottomPadding

    /** Where the article's listen control sits above the gesture bar. */
    val articleControlBottom: Dp get() = CnSpacing.lg + navigationBarBottom

    /** The distance a toast or banner keeps from the bottom edge. */
    val feedbackBottom: Dp
        get() = if (railNavigation) {
            CnSpacing.lg + maxOf(navigationBarBottom, imeBottom)
        } else {
            CnSpacing.lg + maxOf(navBarHeight, imeBottom)
        }

    /**
     * The bottom space a scrolling page leaves for the navigation surface and
     * an optional floating bar. A page beside the rail has no bottom bar to
     * clear, while an open keyboard can take the place of either navigation
     * surface.
     */
    fun contentBottom(overlayHeight: Dp = 0.dp, imeVisible: Boolean = false): Dp {
        val navigation = if (railNavigation) navigationBarBottom else navBarHeight
        val bottom = if (imeVisible) maxOf(navigation, imeBottom) else navigation
        return bottom + CnSpacing.lg + overlayHeight
    }

    /** The default bottom padding of a scrolling page. */
    val bodyBottom: Dp get() = contentBottom()
}

/** The insets in force for the current screen. Defaults to zero for previews and tests. */
val LocalCnInsets = staticCompositionLocalOf { CnInsets() }

/** Reads the real system insets, for the app shell to provide through [LocalCnInsets]. */
@Composable
fun cnSystemInsets(): CnInsets {
    val layoutDirection = LocalLayoutDirection.current
    val statusBar = WindowInsets.statusBars.asPaddingValues()
    val navigationBar = WindowInsets.navigationBars.asPaddingValues()
    val safeSides = WindowInsets.systemBars.union(WindowInsets.displayCutout).asPaddingValues()
    val ime = WindowInsets.ime.asPaddingValues()
    val left = safeSides.calculateLeftPadding(layoutDirection)
    val right = safeSides.calculateRightPadding(layoutDirection)
    val rtl = layoutDirection == LayoutDirection.Rtl
    return CnInsets(
        statusBarTop = statusBar.calculateTopPadding(),
        navigationBarBottom = navigationBar.calculateBottomPadding(),
        safeStart = if (rtl) right else left,
        safeEnd = if (rtl) left else right,
        imeBottom = ime.calculateBottomPadding()
    )
}
