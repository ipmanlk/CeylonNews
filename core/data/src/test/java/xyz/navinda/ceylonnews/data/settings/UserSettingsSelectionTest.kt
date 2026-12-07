package xyz.navinda.ceylonnews.data.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** An absent preference and an explicitly empty one are different choices. */
class UserSettingsSelectionTest {
    @Test
    fun `absent means every source and empty means none`() {
        val settings = UserSettings(
            selectedSourceIds = mapOf("en" to emptyList(), "si" to listOf("ada"))
        )

        assertEquals(emptyList<String>(), settings.sourcesFor("en"))
        assertEquals(listOf("ada"), settings.sourcesFor("si"))
        assertNull(settings.sourcesFor("ta"))
    }
}
