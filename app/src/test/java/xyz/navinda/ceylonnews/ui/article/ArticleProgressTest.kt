package xyz.navinda.ceylonnews.ui.article

import org.junit.Assert.assertEquals
import org.junit.Test

/** The reading progress follows the body, not the hero or the related list. */
class ArticleProgressTest {
    @Test
    fun `body progress starts at the body and ends at its bottom`() {
        assertEquals(0f, bodyProgressFraction(500, 1_000, 2_000, 1_000))
        assertEquals(0.5f, bodyProgressFraction(1_500, 1_000, 2_000, 1_000))
        assertEquals(1f, bodyProgressFraction(2_000, 1_000, 2_000, 1_000))
        assertEquals(1f, bodyProgressFraction(4_000, 1_000, 2_000, 1_000))
    }

    @Test
    fun `a short body counts as read once it is visible`() {
        assertEquals(0f, bodyProgressFraction(0, 1_000, 300, 900))
        assertEquals(1f, bodyProgressFraction(400, 1_000, 300, 900))
    }

    @Test
    fun `restoring maps the stored share back onto the body`() {
        assertEquals(0, bodyRestoreScroll(0f, 1_000, 2_000, 1_000, 3_000))
        assertEquals(1_500, bodyRestoreScroll(0.5f, 1_000, 2_000, 1_000, 3_000))
        assertEquals(2_000, bodyRestoreScroll(1f, 1_000, 2_000, 1_000, 3_000))
    }

    @Test
    fun `restoring a short body falls back to the whole scroll range`() {
        assertEquals(500, bodyRestoreScroll(0.5f, 1_000, 300, 900, 1_000))
    }
}
