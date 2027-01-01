package xyz.navinda.ceylonnews.data.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** One shared rule turns every source choice into the ids a language shows. */
class UserSettingsSelectionTest {
    private val recommended =
        RecommendedSources(mapOf("en" to setOf("news"), "ta" to setOf("tamil")))

    @Test
    fun `a missing language means the recommended list`() {
        val settings = UserSettings()

        assertEquals(
            setOf("news"),
            settings.sourcesFor("en", recommended)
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

        assertNull(settings.sourcesFor("en", recommended))
        assertEquals(setOf("ada"), settings.sourcesFor("si", recommended))
        assertEquals(
            setOf("tamil"),
            settings.sourcesFor("ta", recommended)
        )
    }

    @Test
    fun `missing recommended list means all sources`() {
        assertNull(UserSettings().sourcesFor("si", RecommendedSources.None))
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
