package xyz.navinda.ceylonnews.data.content

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.data.model.ContentBlock
import xyz.navinda.ceylonnews.data.model.Mark
import xyz.navinda.ceylonnews.data.serialization.CnJson

class ContentValidatorTest {
    private fun parse(vararg blocks: String) =
        ContentValidator.parse(1, blocks.map { CnJson.parseToJsonElement(it) })

    @Test
    fun `paragraph keeps its text, marks and safe link`() {
        val content = parse(
            """
            {"type":"paragraph","spans":[
              {"text":"Hello ","marks":["bold"]},
              {"text":"world","marks":[],"href":"https://example.test/story"}
            ]}
            """.trimIndent()
        )

        val paragraph = content.blocks.single() as ContentBlock.Paragraph
        assertEquals("Hello ", paragraph.spans[0].text)
        assertEquals(setOf(Mark.Bold), paragraph.spans[0].marks)
        assertEquals("https://example.test/story", paragraph.spans[1].href)
    }

    @Test
    fun `a javascript link is not actionable`() {
        val content = parse(
            """{"type":"paragraph","spans":[{"text":"tap","marks":[],"href":"javascript:alert(1)"}]}"""
        )

        val paragraph = content.blocks.single() as ContentBlock.Paragraph
        assertNull(paragraph.spans.single().href)
    }

    @Test
    fun `an unknown block type is skipped`() {
        val content = parse(
            """{"type":"marquee","text":"nope"}""",
            """{"type":"divider"}"""
        )

        assertEquals(1, content.blocks.size)
        assertTrue(content.blocks.single() is ContentBlock.Divider)
    }

    @Test
    fun `a list keeps its nested paragraph blocks`() {
        val content = parse(
            """
            {"type":"list","ordered":true,"items":[
              [{"type":"paragraph","spans":[{"text":"one","marks":[]}]}],
              [{"type":"paragraph","spans":[{"text":"two","marks":[]}]}]
            ]}
            """.trimIndent()
        )

        val list = content.blocks.single() as ContentBlock.ListBlock
        assertTrue(list.ordered)
        assertEquals(2, list.items.size)
    }

    @Test
    fun `an oversized span is capped instead of crashing`() {
        val huge = "x".repeat(ContentValidator.MAX_CHARACTERS_PER_SPAN + 500)
        val content = parse("""{"type":"paragraph","spans":[{"text":"$huge","marks":[]}]}""")

        val paragraph = content.blocks.single() as ContentBlock.Paragraph
        assertEquals(ContentValidator.MAX_CHARACTERS_PER_SPAN, paragraph.spans.single().text.length)
    }

    @Test
    fun `a non-primitive field is ignored instead of crashing`() {
        val content = parse(
            """{"type":"heading","level":{"nested":true},"spans":[{"text":"Title","marks":[]}]}""",
            """{"type":"image","url":"https://example.test/a.jpg","width":[],"height":"tall"}""",
            """{"type":"list","ordered":{"x":1},"items":[]}""",
            """{"type":"paragraph","spans":[{"text":"x","marks":[{"bad":true},42]}]}"""
        )

        assertEquals(4, content.blocks.size)
        assertEquals(2, (content.blocks[0] as ContentBlock.Heading).level)
        assertNull((content.blocks[1] as ContentBlock.Image).width)
        assertNull((content.blocks[1] as ContentBlock.Image).height)
        assertEquals(false, (content.blocks[2] as ContentBlock.ListBlock).ordered)
        assertTrue((content.blocks[3] as ContentBlock.Paragraph).spans.single().marks.isEmpty())
    }

    @Test
    fun `blank embed fields read as absent`() {
        val content = parse(
            """{"type":"embed","provider":"","url":"https://example.test/clip.mp4","title":"  "}"""
        )

        val embed = content.blocks.single() as ContentBlock.Embed
        assertEquals("https://example.test/clip.mp4", embed.url)
        assertNull(embed.provider)
        assertNull(embed.title)
    }
}
