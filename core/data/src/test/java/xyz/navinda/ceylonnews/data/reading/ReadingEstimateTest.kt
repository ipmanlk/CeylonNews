package xyz.navinda.ceylonnews.data.reading

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import xyz.navinda.ceylonnews.data.model.Content
import xyz.navinda.ceylonnews.data.model.ContentBlock
import xyz.navinda.ceylonnews.data.model.Span

class ReadingEstimateTest {
    @Test
    fun `words are split on any run of spaces or line breaks`() {
        assertEquals(4, countWords("One  two\nthree four"))
    }

    @Test
    fun `counts words in structured content`() {
        val content = Content(
            version = 1,
            blocks = listOf(
                ContentBlock.Heading(2, listOf(Span("Heading"))),
                ContentBlock.Paragraph(listOf(Span("Body text")))
            )
        )

        assertEquals(3, content.wordCount())
    }

    @Test
    fun `blank content has no estimate`() {
        assertNull(countWords(" \n\t "))
        assertNull(Content(version = 1, blocks = emptyList()).wordCount())
    }
}
