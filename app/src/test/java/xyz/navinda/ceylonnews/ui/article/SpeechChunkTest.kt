package xyz.navinda.ceylonnews.ui.article

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The speech chunker: every chunk fits the engine limit, the chunks cover the
 * whole text without gaps, and boundaries follow sentences before words.
 */
class SpeechChunkTest {
    @Test
    fun `chunks cover the text and stay within the limit`() {
        val text = (1..40).joinToString(" ") { "Sentence number $it has words." }

        val chunks = speechChunks(text, 80)

        assertTrue(chunks.isNotEmpty())
        assertEquals(0, chunks.first().start)
        assertEquals(text.length, chunks.last().end)
        chunks.zipWithNext().forEach { (current, next) ->
            assertEquals(current.end, next.start)
        }
        chunks.forEach { chunk ->
            assertTrue(chunk.end - chunk.start in 1..80)
        }
    }

    @Test
    fun `chunks end after sentence punctuation when possible`() {
        val text = "First sentence. Second sentence. Third sentence."

        val chunks = speechChunks(text, 20)

        assertEquals("First sentence. ", text.substring(chunks[0].start, chunks[0].end))
        assertEquals("Second sentence. ", text.substring(chunks[1].start, chunks[1].end))
        assertEquals("Third sentence.", text.substring(chunks[2].start, chunks[2].end))
    }

    @Test
    fun `a word longer than the limit is cut at the limit`() {
        val text = "x".repeat(25)

        val chunks = speechChunks(text, 10)

        assertEquals(10, chunks[0].end - chunks[0].start)
        assertEquals(text, chunks.joinToString("") { text.substring(it.start, it.end) })
    }

    @Test
    fun `surrogate pairs are not split`() {
        val text = "\uD83D\uDE00".repeat(10)

        val chunks = speechChunks(text, 3)

        chunks.forEach { chunk ->
            val startsAtPair = chunk.start == 0 || !text[chunk.start].isLowSurrogate()
            val endsAtPair = chunk.end == text.length || !text[chunk.end - 1].isHighSurrogate()
            assertTrue("chunk ${chunk.start}..${chunk.end}", startsAtPair && endsAtPair)
        }
        assertEquals(text, chunks.joinToString("") { text.substring(it.start, it.end) })
    }

    @Test
    fun `text within the limit stays one chunk`() {
        val text = "One short sentence."

        assertEquals(listOf(SpeechChunk(0, text.length)), speechChunks(text, 100))
    }

    @Test
    fun `empty text has no chunks`() {
        assertTrue(speechChunks("", 100).isEmpty())
    }
}
