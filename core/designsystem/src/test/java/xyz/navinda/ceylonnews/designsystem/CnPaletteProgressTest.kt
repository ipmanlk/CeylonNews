package xyz.navinda.ceylonnews.designsystem

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.designsystem.tokens.CnColors

/**
 * The theme progress contract: light blends into dark over the first half of
 * the scale and dark blends into true black over the second, with neither end
 * overshooting into the other palette.
 */
class CnPaletteProgressTest {
    @Test
    fun `the ends land exactly on their palettes`() {
        assertEquals(CnColors.Light.background, CnColors.paletteAt(0f).background)
        assertEquals(CnColors.Dark.background, CnColors.paletteAt(1f).background)
        assertEquals(CnColors.Black.background, CnColors.paletteAt(2f).background)
    }

    @Test
    fun `progress clamps outside the scale`() {
        assertEquals(CnColors.Light.background, CnColors.paletteAt(-1f).background)
        assertEquals(CnColors.Black.background, CnColors.paletteAt(3f).background)
    }

    @Test
    fun `the first segment blends light into dark without overshoot`() {
        val light = CnColors.Light.background
        val dark = CnColors.Dark.background
        val halfway = CnColors.paletteAt(0.5f).background
        assertNotEquals(light, halfway)
        assertNotEquals(dark, halfway)
        assertTrue(halfway.red in minOf(light.red, dark.red)..maxOf(light.red, dark.red))
        assertTrue(halfway.green in minOf(light.green, dark.green)..maxOf(light.green, dark.green))
        assertTrue(halfway.blue in minOf(light.blue, dark.blue)..maxOf(light.blue, dark.blue))
    }

    @Test
    fun `the second segment blends dark into black`() {
        val halfway = CnColors.paletteAt(1.5f)
        assertEquals(
            CnColors.lerp(CnColors.Dark, CnColors.Black, 0.5f).background,
            halfway.background
        )
        assertNotEquals(CnColors.Dark.background, halfway.background)
        assertNotEquals(CnColors.Black.background, halfway.background)
    }
}
