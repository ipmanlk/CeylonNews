package xyz.navinda.ceylonnews.data.paging

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ListKeyTest {
    @Test
    fun `source order does not change the feed key`() {
        val first = ListKey.feed("en", listOf("a", "b"))
        val second = ListKey.feed("en", listOf("b", "a"))

        assertEquals(first, second)
    }

    @Test
    fun `a different source set gets a different key`() {
        assertNotEquals(ListKey.feed("en", listOf("a")), ListKey.feed("en", listOf("a", "b")))
    }

    @Test
    fun `search is case and whitespace insensitive`() {
        assertEquals(
            ListKey.search("si", "  Cricket ", emptyList()),
            ListKey.search("si", "cricket", emptyList())
        )
    }

    @Test
    fun `search sources scope the key`() {
        assertNotEquals(
            ListKey.search("en", "cricket", emptyList()),
            ListKey.search("en", "cricket", listOf("daily-news"))
        )
        assertEquals(
            ListKey.search("en", "cricket", listOf("b", "a")),
            ListKey.search("en", "cricket", listOf("a", "b"))
        )
    }

    @Test
    fun `freshness is stale when never refreshed or past the window`() {
        assertTrue(Freshness.isStale(lastRefreshedAt = null, nowMillis = 1_000, windowMillis = 600))
        assertTrue(
            Freshness.isStale(lastRefreshedAt = 1_000, nowMillis = 1_700, windowMillis = 600)
        )
        assertFalse(
            Freshness.isStale(lastRefreshedAt = 1_000, nowMillis = 1_500, windowMillis = 600)
        )
    }
}
