package xyz.navinda.ceylonnews.designsystem

import androidx.compose.ui.graphics.Color
import kotlin.math.pow
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.designsystem.tokens.CnColors

class CnColorsContrastTest {
    @Test
    fun `informative metadata color passes AA on every surface`() {
        listOf(
            "light" to (CnColors.Light.textSecondary to CnColors.Light.card),
            "dark" to (CnColors.Dark.textSecondary to CnColors.Dark.card),
            "amoled" to (CnColors.Black.textSecondary to CnColors.Black.card)
        ).forEach { (name, colors) ->
            assertTrue(
                "$name metadata contrast was ${contrast(colors.first, colors.second)}",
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
