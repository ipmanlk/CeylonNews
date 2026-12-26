package xyz.navinda.ceylonnews.ui.common.feed

import org.junit.Assert.assertEquals
import org.junit.Test
import xyz.navinda.ceylonnews.data.feed.toFeedItem

/** Visible rows must be reported as story positions, whatever other rows are around them. */
class VisibleStoryIndicesTest {
    private val stories = (0 until 8).map { testStoredStory("story-$it").toFeedItem(false) }
    private val rows = homeFeedRows(
        items = stories,
        resume = null,
        showAllRead = false,
        includeCarousel = true
    )

    @Test
    fun `the carousel counts as the first stories`() {
        assertEquals(listOf(0, 1, 2, 3), indices(first = 0, last = 1))
    }

    @Test
    fun `headings and the footer are left out`() {
        val last = rows.lastIndex
        assertEquals(listOf(6, 7), indices(first = last - 2, last = last))
        assertEquals(emptyList<Int>(), indices(first = last, last = last))
    }

    @Test
    fun `nothing visible reports nothing`() {
        assertEquals(emptyList<Int>(), indices(first = -1, last = -1))
    }

    private fun indices(first: Int, last: Int): List<Int> = visibleStoryIndices(
        VisibleRows(first = first, last = last, atTop = false, rows = rows, count = stories.size)
    )
}
