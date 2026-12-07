package xyz.navinda.ceylonnews.data.model

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The theme contract: System follows the OS flag, explicit choices ignore it,
 * and an empty or unknown store resolves to System.
 */
class ThemeChoiceTest {
    @Test
    fun `system follows the os flag`() {
        assertEquals(ThemeChoice.Dark, ThemeChoice.System.resolve(systemDark = true))
        assertEquals(ThemeChoice.Light, ThemeChoice.System.resolve(systemDark = false))
    }

    @Test
    fun `explicit choices ignore the os flag`() {
        assertEquals(ThemeChoice.Dark, ThemeChoice.Dark.resolve(systemDark = false))
        assertEquals(ThemeChoice.Light, ThemeChoice.Light.resolve(systemDark = true))
        assertEquals(ThemeChoice.Black, ThemeChoice.Black.resolve(systemDark = false))
        assertEquals(ThemeChoice.Black, ThemeChoice.Black.resolve(systemDark = true))
    }

    @Test
    fun `stored values parse with system as the default`() {
        assertEquals(ThemeChoice.System, ThemeChoice.fromValue("system"))
        assertEquals(ThemeChoice.Light, ThemeChoice.fromValue("light"))
        assertEquals(ThemeChoice.Dark, ThemeChoice.fromValue("dark"))
        assertEquals(ThemeChoice.Black, ThemeChoice.fromValue("black"))
        assertEquals(ThemeChoice.System, ThemeChoice.fromValue(null))
        assertEquals(ThemeChoice.System, ThemeChoice.fromValue("sepia"))
    }
}
