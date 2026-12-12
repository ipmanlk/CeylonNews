package xyz.navinda.ceylonnews.designsystem

import androidx.compose.ui.graphics.Color
import kotlin.math.pow
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.designsystem.tokens.CnColors

class CnColorsContrastTest {
    @Test
    fun `informative text passes AA on every surface`() {
        listOf(
            "light secondary" to (CnColors.Light.textSecondary to CnColors.Light.card),
            "dark secondary" to (CnColors.Dark.textSecondary to CnColors.Dark.card),
            "amoled secondary" to (CnColors.Black.textSecondary to CnColors.Black.card),
            "light muted" to (CnColors.Light.textMuted to CnColors.Light.background),
            "dark muted" to (CnColors.Dark.textMuted to CnColors.Dark.background),
            "amoled muted" to (CnColors.Black.textMuted to CnColors.Black.background),
            "light filled accent" to (CnColors.Light.onAccent to CnColors.Light.accentStrong),
            "dark filled accent" to (CnColors.Dark.onAccent to CnColors.Dark.accentStrong),
            "amoled filled accent" to (CnColors.Black.onAccent to CnColors.Black.accentStrong),
            "light action" to (CnColors.Light.accent to CnColors.Light.card),
            "light action on background" to (CnColors.Light.accent to CnColors.Light.background),
            "light danger" to (CnColors.Light.danger to CnColors.Light.card),
            "light danger on background" to (CnColors.Light.danger to CnColors.Light.background),
            "dark danger" to (CnColors.Dark.danger to CnColors.Dark.card),
            "dark danger on background" to (CnColors.Dark.danger to CnColors.Dark.background),
            "amoled danger" to (CnColors.Black.danger to CnColors.Black.card),
            "amoled danger on background" to (CnColors.Black.danger to CnColors.Black.background)
        ).forEach { (name, colors) ->
            assertTrue(
                "$name contrast was ${contrast(colors.first, colors.second)}",
                contrast(colors.first, colors.second) >= AA_CONTRAST
            )
        }
    }

    private fun contrast(foreground: Color, background: Color): Double {
        fun channel(value: Float): Double {
            val srgb = value.toDouble()
            return if (srgb <= 0.03928) srgb / 12.92 else ((srgb + 0.055) / 1.055).pow(2.4)
        }

        fun luminance(color: Color): Double =
            0.2126 * channel(color.red) +
                0.7152 * channel(color.green) +
                0.0722 * channel(color.blue)

        val lighter = maxOf(luminance(foreground), luminance(background))
        val darker = minOf(luminance(foreground), luminance(background))
        return (lighter + 0.05) / (darker + 0.05)
    }

    private companion object {
        const val AA_CONTRAST = 4.5
    }
}
