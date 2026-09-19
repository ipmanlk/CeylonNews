package xyz.navinda.ceylonnews.designsystem

import android.os.Build
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import dev.chrisbanes.haze.HazeState
import xyz.navinda.ceylonnews.designsystem.tokens.CnColors
import xyz.navinda.ceylonnews.designsystem.tokens.CnFonts
import xyz.navinda.ceylonnews.designsystem.tokens.CnMotion
import xyz.navinda.ceylonnews.designsystem.tokens.CnPalette
import xyz.navinda.ceylonnews.designsystem.tokens.LocalCnContentFont

/** The active palette. Screens read colours from here instead of naming hex values. */
val LocalCnColors = staticCompositionLocalOf { CnColors.Light }

/**
 * Whether backdrop blur is available. The shell and the app enable it on API 32
 * and above; screens fall back to a flat translucent colour when it is off, and
 * tests turn it off so rendering does not depend on a GPU.
 */
val LocalCnBlurEnabled = staticCompositionLocalOf { true }

/**
 * The blur state the shell owns. A screen marks the content that should blur
 * with `Modifier.cnHazeSource()`; the glass surfaces read this state and blur
 * whatever the content registered behind them.
 */
val LocalCnHazeState = staticCompositionLocalOf<HazeState?> { null }

/**
 * Applies the palette, the content font, animates the palette across a theme
 * change and paints the window background so the first frame is already in the
 * stored theme. The cross-fade uses the same duration and curve as the
 * stylesheet.
 */
@Composable
fun CnTheme(
    darkTheme: Boolean = false,
    amoled: Boolean = false,
    blurEnabled: Boolean = true,
    contentFont: FontFamily = CnFonts.Inter,
    content: @Composable () -> Unit
) {
    val palette = rememberAnimatedPalette(darkTheme, amoled)
    CompositionLocalProvider(
        LocalCnColors provides palette,
        LocalCnContentFont provides contentFont,
        LocalCnBlurEnabled provides
            (blurEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S_V2)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(palette.background)
        ) {
            content()
        }
    }
}

/**
 * Blends across the light, dark and black palettes over the theme duration.
 * The first composition starts at its target, so launching in dark does not
 * fade from light; only a later switch animates. AMOLED without dark resolves
 * to light, keeping the flag combination total.
 */
@Composable
private fun rememberAnimatedPalette(darkTheme: Boolean, amoled: Boolean): CnPalette {
    val target = when {
        amoled && darkTheme -> 2f
        darkTheme -> 1f
        else -> 0f
    }
    val progress by animateFloatAsState(
        targetValue = target,
        animationSpec = CnMotion.tween(CnMotion.themeMs),
        label = "theme"
    )
    return remember(progress) {
        when {
            progress < 0.5f -> CnColors.Light
            progress < 1.5f -> CnColors.lerp(CnColors.Light, CnColors.Dark, progress)
            else -> CnColors.lerp(CnColors.Dark, CnColors.Black, progress - 1f)
        }
    }
}
