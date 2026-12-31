package xyz.navinda.ceylonnews.ingest.engine.block

import kotlinx.serialization.json.JsonNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.engine.text.Text

class ArticleBlockConverterTest {
    private val base = "https://example.com/news/story"

    @Test
    fun `converter builds every reader block and preserves inline marks`() {
        val html = """
            <article>
              <h2>Storm warning</h2>
              <p>Hello <strong>world</strong> and <a href="/more">more</a>.</p>
              <ul><li>One</li><li>Two <em>emph</em></li></ul>
              <blockquote><p>Quote text.</p></blockquote>
              <figure><img src="/img/photo.jpg" alt="A photo" width="1200" height="630">
                <figcaption>Caption text</figcaption></figure>
              <table><thead><tr><th>H1</th><th>H2</th></tr></thead>
                <tbody><tr><td>a</td><td>b</td></tr></tbody></table>
              <hr>
              <iframe src="https://www.youtube.com/embed/abc12345678?start=1" title="Clip"></iframe>
            </article>
        """.trimIndent()

        val blocks = ArticleBlockConverter.convert(html, base)

        assertEquals(
            listOf("heading", "paragraph", "list", "quote", "image", "table", "divider", "embed"),
            blocks.map(::typeOf)
        )
        val paragraph = blocks[1] as ArticleContentBlock.Paragraph
        assertEquals("world", paragraph.spans[1].text)
        assertEquals(listOf("bold"), paragraph.spans[1].marks)
        assertEquals("https://example.com/more", paragraph.spans[3].href)
        val image = blocks[4] as ArticleContentBlock.Image
        assertEquals("https://example.com/img/photo.jpg", image.url)
        assertEquals("Caption text", image.caption?.single()?.text)
        assertEquals("youtube", (blocks.last() as ArticleContentBlock.Embed).provider)
        assertTrue(ArticleBlockConverter.plainText(blocks).contains("Quote text."))
    }

    @Test
    fun `a video inside a figure is an embed not a dropped figure`() {
        val blocks = ArticleBlockConverter.convert(
            """
            <figure><iframe src="https://www.youtube.com/embed/abc12345678" title="Clip"></iframe>
              <figcaption>Caption</figcaption></figure>
            <figure><video><source src="https://example.com/clip.webm">
              <source src="https://example.com/clip.mp4"></video></figure>
            """.trimIndent(),
            base
        )

        val embeds = blocks.filterIsInstance<ArticleContentBlock.Embed>()
        assertEquals(2, embeds.size)
        assertEquals("https://www.youtube.com/watch?v=abc12345678", embeds[0].url)
        assertEquals("https://example.com/clip.webm", embeds[1].url)
    }

    @Test
    fun `publisher placeholder images are dropped from the reader`() {
        val blocks = ArticleBlockConverter.convert(
            """
            <p>Useful reporting with enough detail for readers.</p>
            <img src="https://static.example.com/grey-placeholder.png">
            <img src="https://static.example.com/1x1.gif">
            <img src="https://static.example.com/photo.jpg">
            """.trimIndent(),
            base
        )

        assertEquals(
            listOf("https://static.example.com/photo.jpg"),
            blocks.filterIsInstance<ArticleContentBlock.Image>().map { it.url }
        )
    }

    @Test
    fun `block JSON keeps the established schema including nullable image fields`() {
        val block = ArticleContentBlock.Image(
            url = "https://example.com/photo.jpg",
            alt = "",
            width = null,
            height = null,
            caption = null,
            href = null
        )

        val json = block.json()

        assertEquals(JsonNull, json["width"])
        assertEquals(JsonNull, json["height"])
        assertEquals(JsonNull, json["caption"])
        assertEquals(JsonNull, json["href"])
    }

    @Test
    fun `converter drops hostile markup and unsupported links`() {
        val blocks = ArticleBlockConverter.convert(
            """<p onclick="steal()">Safe <script>alert('x')</script>
                <a href="javascript:alert(1)">click</a>
                <iframe src="https://evil.example/embed"></iframe><b>bold</b></p>""",
            base
        )
        val plainText = ArticleBlockConverter.plainText(blocks).lowercase()

        assertTrue(plainText.contains("safe"))
        assertTrue(plainText.contains("bold"))
        assertFalse(plainText.contains("alert"))
        assertFalse(plainText.contains("steal"))
        assertFalse(plainText.contains("evil.example"))
        val spans = blocks.filterIsInstance<ArticleContentBlock.Paragraph>().flatMap { it.spans }
        assertTrue(spans.none { it.href?.startsWith("javascript:") == true })
    }

    @Test
    fun `converter caps span count and text by Unicode code point`() {
        val repeated = buildString {
            append("<p>")
            repeat(2_500) { append("<span>😀</span>") }
            append("</p>")
        }
        val spanBlocks = ArticleBlockConverter.convert(repeated, base)
        val spans = (spanBlocks.single() as ArticleContentBlock.Paragraph).spans
        assertTrue(spans.size <= ArticleBlockConverter.MAX_SPANS_PER_BLOCK)

        val huge = "😀".repeat(ArticleBlockConverter.MAX_SPAN_CODE_POINTS + 10)
        val hugeBlocks = ArticleBlockConverter.convert("<p>$huge</p>", base)
        val text = (hugeBlocks.single() as ArticleContentBlock.Paragraph).spans.single().text
        assertEquals(
            ArticleBlockConverter.MAX_SPAN_CODE_POINTS,
            text.codePointCount(0, text.length)
        )
    }

    @Test
    fun `converter drops images from the bundled advertising host list`() {
        val blocks = ArticleBlockConverter.convert(
            "<p>Text</p><img src='https://doubleclick.net/ad.jpg'>",
            base
        )

        assertEquals(1, blocks.size)
        assertTrue(blocks.first() is ArticleContentBlock.Paragraph)
    }

    @Test
    fun `empty and unsupported-only input produce no blocks`() {
        listOf(
            "",
            "  ",
            "<script>only()</script>",
            "<iframe src=\"https://ads.example/frame\"></iframe>"
        )
            .forEach { html -> assertTrue(ArticleBlockConverter.convert(html, base).isEmpty()) }
    }

    private fun typeOf(block: ArticleContentBlock): String = when (block) {
        is ArticleContentBlock.Paragraph -> "paragraph"
        is ArticleContentBlock.Heading -> "heading"
        is ArticleContentBlock.Image -> "image"
        is ArticleContentBlock.ListBlock -> "list"
        is ArticleContentBlock.Quote -> "quote"
        is ArticleContentBlock.Table -> "table"
        ArticleContentBlock.Divider -> "divider"
        is ArticleContentBlock.Embed -> "embed"
    }
}
