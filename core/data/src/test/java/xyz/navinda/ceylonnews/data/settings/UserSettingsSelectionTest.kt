package xyz.navinda.ceylonnews.data.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** One shared rule turns every source choice into the ids a language shows. */
class UserSettingsSelectionTest {
    @Test
    fun `a missing language means the recommended list`() {
        val settings = UserSettings()

        assertEquals(
            RecommendedSources.idsFor("en"),
            settings.sourcesFor("en")
        )
        assertEquals(SourceChoice.Recommended, settings.choiceFor("si"))
    }

    @Test
    fun `All means every source and Only means exactly its ids`() {
        val settings = UserSettings(
            sourceChoices = mapOf(
                "en" to SourceChoice.All,
                "si" to SourceChoice.Only(setOf("ada"))
            )
        )

        assertNull(settings.sourcesFor("en"))
        assertEquals(setOf("ada"), settings.sourcesFor("si"))
        assertEquals(
            RecommendedSources.idsFor("ta"),
            settings.sourcesFor("ta")
        )
    }

    @Test
    fun `an Only choice can never be empty`() {
        var failed = false
        try {
            SourceChoice.Only(emptySet())
        } catch (_: IllegalArgumentException) {
            failed = true
        }

        assertEquals(true, failed)
    }
}
