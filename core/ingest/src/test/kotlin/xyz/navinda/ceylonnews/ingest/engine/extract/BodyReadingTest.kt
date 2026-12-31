package xyz.navinda.ceylonnews.ingest.engine.extract

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.recipe.Extractor
import xyz.navinda.ceylonnews.ingest.recipe.RecipePattern
import xyz.navinda.ceylonnews.ingest.recipe.Replacement
import xyz.navinda.ceylonnews.ingest.recipe.Value

class BodyReadingTest {
    private val entryHtml = """
        <div class="entry-content">
          <p>First paragraph with <a href="https://example.lk/reference">a link</a>.</p>
          <img src="https://cdn.example.lk/photo.jpg" alt="A photo" width="640" height="360">
          <p>Second paragraph.</p>
        </div>
        <div class="other">Another body.</div>
    """.trimIndent()

    @Test
    fun `a css body keeps paragraphs links and images`() {
        val source = ExtractionSource.ofPage(entryHtml, "https://example.lk/news/42/story")

        val body = ExtractorReader.readBody(
            Value.One(Extractor(css = ".entry-content")),
            source
        )

        assertTrue(body.orEmpty().contains("<p>First paragraph with <a href="))
        assertTrue(body.orEmpty().contains("https://example.lk/reference"))
        assertTrue(body.orEmpty().contains("<img"))
        assertTrue(body.orEmpty().contains("https://cdn.example.lk/photo.jpg"))
        assertTrue(body.orEmpty().contains("<p>Second paragraph.</p>"))
    }

    @Test
    fun `a readable body keeps paragraphs links and images`() {
        val source = ExtractionSource.ofPage(
            """
            <html><body>
              <nav><a href="/">Home</a></nav>
              <article>
                <h1>A headline for the page</h1>
                <p>The first paragraph carries the story and links to
                   <a href="https://example.lk/reference">a reference</a>.</p>
                <img src="https://cdn.example.lk/photo.jpg" alt="A photo">
                <p>The second paragraph adds details and has enough words
                   for Readability to keep the whole article together.</p>
              </article>
            </body></html>
            """.trimIndent(),
            "https://example.lk/news/42/story"
        )

        val body = ExtractorReader.readBody(Value.One(Extractor(readable = true)), source)

        assertTrue(body.orEmpty().contains("<p>"))
        assertTrue(body.orEmpty().contains("<a href="))
        assertTrue(body.orEmpty().contains("https://cdn.example.lk/photo.jpg"))
        assertFalse(body.orEmpty().contains("<nav>"))
    }

    @Test
    fun `body candidates are given one at a time in order`() {
        val source = ExtractionSource.ofPage(entryHtml)
        val value = Value.Many(
            listOf(
                Extractor(css = ".missing"),
                Extractor(css = ".entry-content"),
                Extractor(css = ".other")
            )
        )

        val candidates = ExtractorReader.bodyCandidates(value, source)
        assertEquals(2, candidates.size)
        assertEquals(candidates.first(), ExtractorReader.readBody(value, source))
        assertTrue(candidates.first().contains("First paragraph"))
        assertTrue(candidates[1].contains("Another body."))
    }

    @Test
    fun `a json body keeps the text it reads`() {
        val source = ExtractionSource.ofJson(
            Json.parseToJsonElement("""{"content":{"rendered":"<p>Body from json</p>"}}""")
        )

        val body = ExtractorReader.readBody(
            Value.One(Extractor(json = "content.rendered")),
            source
        )

        assertEquals("<p>Body from json</p>", body)
    }

    @Test
    fun `a body with all joins every match`() {
        val source = ExtractionSource.ofPage(
            """<div class="block"><p>One</p></div><div class="block"><p>Two</p></div>"""
        )

        val body = ExtractorReader.readBody(
            Value.One(Extractor(css = ".block", all = true)),
            source
        )

        assertTrue(body.orEmpty().contains("One"))
        assertTrue(body.orEmpty().contains("Two"))
        assertTrue(body.orEmpty().contains("\n"))
    }

    @Test
    fun `match and replace run on a body as usual`() {
        val source = ExtractionSource.ofPage(
            """<div class="entry-content"><p>Secret words.</p></div>"""
        )

        val body = ExtractorReader.readBody(
            Value.One(
                Extractor(
                    css = ".entry-content",
                    replace = listOf(Replacement(RecipePattern("Secret"), "Hidden"))
                )
            ),
            source
        )

        assertTrue(body.orEmpty().contains("Hidden words."))
        assertFalse(body.orEmpty().contains("Secret"))
    }
}
