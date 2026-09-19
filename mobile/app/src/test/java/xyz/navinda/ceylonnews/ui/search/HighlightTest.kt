package xyz.navinda.ceylonnews.ui.search

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.ui.common.highlightedText
import xyz.navinda.ceylonnews.ui.common.matchRanges

/**
 * The snippet-highlight contract: every query word is marked wherever it
 * appears regardless of case, anything else stays unmarked, and an empty query
 * or snippet marks nothing.
 */
class HighlightTest {
    private val mark = SpanStyle(fontWeight = FontWeight.Bold, color = Color.Red)
    private val plain = SpanStyle(color = Color.Black)

    @Test
    fun `each query word is marked case-insensitively`() {
        val marked = highlightedText("HOUSING units face delays", "housing delays", plain, mark)

        assertEquals("HOUSING units face delays", marked.toString())
        val ranges = marked.spanStyles.map { it.start to it.end }.toSet()
        assertTrue(ranges.contains(0 to 7))
        assertTrue(ranges.contains(19 to 25))
    }

    @Test
    fun `repeated matches all mark`() {
        val marked = highlightedText("rain, rain and more rain", "rain", plain, mark)

        assertEquals(3, marked.spanStyles.count { it.item == mark })
    }

    @Test
    fun `query punctuation never becomes a pattern`() {
        val marked = highlightedText("prices (up) 10%?", "(up) 10%?", plain, mark)

        assertTrue(marked.spanStyles.map { it.start to it.end }.contains(7 to 11))
    }

    @Test
    fun `an empty query marks nothing`() {
        val marked = highlightedText("plain snippet", "   ", plain, mark)

        assertTrue(marked.spanStyles.none { it.item == mark })
    }

    @Test
    fun `an empty snippet stays empty`() {
        val marked = highlightedText("", "news", plain, mark)

        assertEquals("", marked.toString())
        assertTrue(marked.spanStyles.none { it.item == mark })
    }

    @Test
    fun `ranges cover each word occurrence`() {
        assertEquals(
            listOf(0..6, 19..24),
            matchRanges("HOUSING units face delays", "housing delays")
        )
        assertEquals(emptyList<IntRange>(), matchRanges("plain", "   "))
    }
}
