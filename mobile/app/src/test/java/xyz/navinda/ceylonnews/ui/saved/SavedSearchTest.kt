package xyz.navinda.ceylonnews.ui.saved

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.data.db.entity.SavedEntity

/**
 * The saved-search contract: a row matches on title or source ignoring case,
 * and blank queries match everything so clearing restores the list.
 */
class SavedSearchTest {
    @Test
    fun `title and source match ignoring case`() {
        assertTrue(row("Fuel prices revised", "Ada Derana").matches("fuel"))
        assertTrue(row("Fuel prices revised", "Ada Derana").matches("ADA"))
        assertTrue(row("Fuel prices revised", "Ada Derana").matches("derana"))
    }

    @Test
    fun `unrelated queries do not match`() {
        assertFalse(row("Fuel prices revised", "Ada Derana").matches("cricket"))
    }

    @Test
    fun `blank queries match everything`() {
        assertTrue(row("Fuel prices revised", "Ada Derana").matches(""))
        assertTrue(row("Fuel prices revised", "Ada Derana").matches("   "))
    }

    private fun row(title: String, source: String) = SavedEntity(
        articleId = "1",
        savedAt = 1_000,
        title = title,
        sourceName = source,
        imageUrl = null,
        ingestedAt = 1_000
    )
}
