package xyz.navinda.ceylonnews.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import xyz.navinda.ceylonnews.data.settings.SourceChoice
import xyz.navinda.ceylonnews.ui.common.SourcePill
import xyz.navinda.ceylonnews.ui.common.SourceSelectionRules

/** The dialog's pure selection rules. */
class SourceSelectionRulesTest {
    private val sources = listOf(
        SourcePill("ada", "Ada"),
        SourcePill("bbc", "BBC"),
        SourcePill("derana", "Derana")
    )
    private val recommended = setOf("bbc", "derana", "missing")

    @Test
    fun `checked boxes show the recommended list for Recommended`() {
        assertEquals(
            setOf("bbc", "derana"),
            SourceSelectionRules.checkedIds(SourceChoice.Recommended, sources, recommended)
        )
    }

    @Test
    fun `checked boxes show every source for All`() {
        assertEquals(
            setOf("ada", "bbc", "derana"),
            SourceSelectionRules.checkedIds(SourceChoice.All, sources, recommended)
        )
    }

    @Test
    fun `checked boxes show the chosen ids that are available`() {
        assertEquals(
            setOf("ada"),
            SourceSelectionRules.checkedIds(
                SourceChoice.Only(setOf("ada", "gone")),
                sources,
                recommended
            )
        )
    }

    @Test
    fun `a tap adds or removes one box without narrowing to it`() {
        val checked = setOf("bbc")
        val added = SourceSelectionRules.toggle(checked, "ada")
        assertEquals(setOf("bbc", "ada"), added)
        assertEquals(setOf("ada"), SourceSelectionRules.toggle(added, "bbc"))
    }

    @Test
    fun `an empty set has no choice`() {
        assertNull(SourceSelectionRules.choiceFor(emptySet(), sources, recommended))
    }

    @Test
    fun `the recommended set resolves to Recommended`() {
        assertEquals(
            SourceChoice.Recommended,
            SourceSelectionRules.choiceFor(setOf("bbc", "derana"), sources, recommended)
        )
    }

    @Test
    fun `the full set resolves to All`() {
        assertEquals(
            SourceChoice.All,
            SourceSelectionRules.choiceFor(setOf("ada", "bbc", "derana"), sources, recommended)
        )
    }

    @Test
    fun `any other non-empty set resolves to Only`() {
        assertEquals(
            SourceChoice.Only(setOf("ada")),
            SourceSelectionRules.choiceFor(setOf("ada"), sources, recommended)
        )
    }
}
