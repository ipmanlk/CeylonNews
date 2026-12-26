package xyz.navinda.ceylonnews.ingest.engine

import java.time.Instant
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.recipe.ArticleAs
import xyz.navinda.ceylonnews.ingest.recipe.ArticleImage
import xyz.navinda.ceylonnews.ingest.recipe.ArticleSource
import xyz.navinda.ceylonnews.ingest.recipe.Embedded
import xyz.navinda.ceylonnews.ingest.recipe.Extractor
import xyz.navinda.ceylonnews.ingest.recipe.ExtractorText
import xyz.navinda.ceylonnews.ingest.recipe.Fetch
import xyz.navinda.ceylonnews.ingest.recipe.Value
import xyz.navinda.ceylonnews.ingest.recipe.Via

class ArticleReducedCopyTest {
    private val support = ArticleTestSupport
    private val url = "https://example.lk/news/77/rail"

    @Test
    fun `stored page copy gives the same result as the original page`() = runTest {
        val original = support.pageHtml(
            body = """
                <p>The night train reached Kandy after crews cleared a fallen tree.</p>
                <figure>
                  <img src="/media/train.jpg" alt="Train" width="900" height="600">
                  <figcaption>Night train at the station</figcaption>
                </figure>
                <noscript>
                  <img data-src="/media/noscript.jpg" alt="Noscript" width="640" height="420">
                </noscript>
            """.trimIndent(),
            head = """
                <style>.hidden { display: none; }</style>
                <script>window.analytics();</script>
                <script type="application/ld+json">
                  {"@type":"NewsArticle","headline":"Night train reaches Kandy"}
                </script>
            """.trimIndent()
        ).replace(
            "</article>",
            "<!-- saved comment --><svg><circle r=\"2\"></circle></svg>" +
                "<img src=\"data:image/gif;base64,AAAA\" alt=\"pixel\"></article>"
        )
        val renderer = RecordingRenderer { RenderResult.Data(original, finalUrl = url) }
        val recipe = support.recipe()
        val runner = support.runner(renderer = renderer)

        val fetched = runner.fetch(recipe, "test-source", ArticleRef(url = url), Lane.TAP)

        assertEquals(ArticleAs.PAGE, fetched.kind)
        val copy = fetched.content.orEmpty()
        assertTrue(copy.toByteArray(Charsets.UTF_8).size <= PageReducer.MAX_BYTES)
        assertTrue(copy.contains("application/ld+json"))
        assertFalse(copy.contains("window.analytics"))
        assertFalse(copy.contains("display: none"))
        assertFalse(copy.contains("saved comment"))
        assertFalse(copy.contains("<svg"))
        assertFalse(copy.contains("data:image"))

        val fromCopy = runner.process(recipe, fetched)
        val fromOriginal = runner.process(recipe, fetched.copy(content = original))

        assertTrue(fromCopy is ArticleResult.Success)
        assertTrue(fromOriginal is ArticleResult.Success)
        assertEquals(fromOriginal, fromCopy)
        assertEquals("Invented report on the harbour", (fromCopy as ArticleResult.Success).title)
    }

    @Test
    fun `stored json copy gives the same result as the original json`() = runTest {
        val original = """
            {
              "title": { "rendered": "Night train reaches Kandy" },
              "content": { "rendered": ${JsonPrimitive(
            "<p>The night train reached Kandy after crews cleared a fallen tree.</p>"
        )} },
              "date": "2026-12-04T09:10:00+05:30",
              "extra": "kept compact"
            }
        """.trimIndent()
        val entry = ArticleSource(
            kind = ArticleAs.JSON,
            fetch = Fetch(
                url = "https://example.lk/wp-json/posts/77",
                via = listOf(Via.BROWSER)
            ),
            body = Value.One(Extractor(json = "content.rendered")),
            title = Value.One(Extractor(json = "title.rendered")),
            published = Value.One(Extractor(json = "date"))
        )
        val renderer = RecordingRenderer { RenderResult.Data(original) }
        val recipe = support.recipe(from = listOf(entry))
        val runner = support.runner(renderer = renderer)

        val fetched = runner.fetch(recipe, "test-source", ArticleRef(url = url), Lane.TAP)

        assertEquals(ArticleAs.JSON, fetched.kind)
        val copy = fetched.content.orEmpty()
        assertTrue(copy.toByteArray(Charsets.UTF_8).size <= PageReducer.MAX_BYTES)
        assertFalse(copy.contains("\n"))
        val fromCopy = runner.process(recipe, fetched)
        val fromOriginal = runner.process(recipe, fetched.copy(content = original))

        assertTrue(fromCopy is ArticleResult.Success)
        assertEquals(fromOriginal, fromCopy)
        assertEquals(
            Instant.parse("2026-12-04T03:40:00Z"),
            (fromCopy as ArticleResult.Success).published?.at
        )
    }

    @Test
    fun `stored embedded json page copy gives the same result as the original page`() = runTest {
        val storyJson = "{" +
            "\"story\":{\"title\":\"Embedded headline\"," +
            "\"body\":\"<p>The embedded body carries the same report after the page " +
            "reduction completes.</p>\"}}"

        val original = support.pageHtml(
            body = "<p>Visible page shell text.</p><p>Nothing here should win.</p>",
            head = """
                <script id="__NEXT_DATA__" type="application/json">$storyJson</script>
                <script>window.unrelated = true;</script>
            """.trimIndent()
        )
        val find = Value.One(
            Extractor(css = "script#__NEXT_DATA__", text = ExtractorText.HTML)
        )
        val entry = ArticleSource(
            kind = ArticleAs.JSON,
            fetch = Fetch(url = "{url}", via = listOf(Via.BROWSER)),
            embedded = Embedded(find = find),
            body = Value.One(Extractor(json = "story.body")),
            title = Value.One(Extractor(json = "story.title"))
        )
        val renderer = RecordingRenderer { RenderResult.Data(original, finalUrl = url) }
        val recipe = support.recipe(from = listOf(entry))
        val runner = support.runner(renderer = renderer)

        val fetched = runner.fetch(recipe, "test-source", ArticleRef(url = url), Lane.TAP)

        assertEquals(ArticleAs.JSON, fetched.kind)
        val copy = fetched.content.orEmpty()
        assertTrue(copy.contains("__NEXT_DATA__"))
        assertFalse(copy.contains("unrelated"))
        val fromCopy = runner.process(recipe, fetched)
        val fromOriginal = runner.process(recipe, fetched.copy(content = original))

        assertTrue(fromCopy is ArticleResult.Success)
        assertEquals(fromOriginal, fromCopy)
        val success = fromCopy as ArticleResult.Success
        assertEquals("Embedded headline", success.title)
        assertTrue(success.text.contains("embedded body"))
    }

    @Test
    fun `stored inline and excerpt copies give the same result as the list values`() = runTest {
        val time = ParsedTime(
            at = Instant.parse("2026-12-04T02:00:00Z"),
            precision = TimePrecision.EXACT,
            source = TimeSource.LIST,
            confidence = 90
        )
        val image = ImageRef("https://cdn.example.lk/card.jpg", 800, 600)
        val inlineRecipe = support.recipe(from = listOf(support.inline()))
        val excerptRecipe = support.recipe(from = listOf(support.excerpt()))
        val runner = support.runner()

        val inlineFetched = runner.fetch(
            inlineRecipe,
            "test-source",
            ArticleRef(
                url = url,
                title = "Inline headline",
                time = time,
                image = image,
                inlineBody = "<p>Residents lined the street as the new bus service arrived " +
                    "and carried passengers across town.</p>"
            ),
            Lane.TAP
        )
        val excerptFetched = runner.fetch(
            excerptRecipe,
            "test-source",
            ArticleRef(
                url = url,
                title = "Excerpt headline",
                time = time,
                image = image,
                excerpt = "A short list excerpt sent with the story card for this report."
            ),
            Lane.TAP
        )

        assertEquals(ArticleAs.INLINE, inlineFetched.kind)
        assertEquals(ArticleAs.EXCERPT, excerptFetched.kind)
        assertEquals(
            runner.process(inlineRecipe, inlineFetched),
            runner.process(inlineRecipe, inlineFetched.copy())
        )
        assertEquals(
            runner.process(excerptRecipe, excerptFetched),
            runner.process(excerptRecipe, excerptFetched.copy())
        )
        assertTrue(runner.process(inlineRecipe, inlineFetched) is ArticleResult.Success)
        assertTrue(runner.process(excerptRecipe, excerptFetched) is ArticleResult.Success)
    }

    @Test
    fun `a huge page or json answer is refused as too large`() = runTest {
        val hugeText = "A".repeat(PageReducer.MAX_BYTES + 2048)
        val hugePage = "<html><body><p>$hugeText</p></body></html>"
        val pageRenderer = RecordingRenderer { RenderResult.Data(hugePage) }
        val pageRecipe = support.recipe()
        val pageRunner = support.runner(renderer = pageRenderer)

        val pageRaw = pageRunner.fetch(pageRecipe, "test-source", ArticleRef(url = url), Lane.TAP)

        assertEquals(FailureKind.TOO_LARGE, pageRaw.failure)
        assertEquals("page_too_large", pageRaw.detail)
        assertTrue(pageRaw.tried.contains("page:too_large"))
        val pageFailed = pageRunner.process(pageRecipe, pageRaw)
        assertTrue(pageFailed is ArticleResult.Failed)
        assertEquals(FailureKind.TOO_LARGE, (pageFailed as ArticleResult.Failed).kind)

        val hugeJson = """{"content":{"rendered":"${"B".repeat(PageReducer.MAX_BYTES + 2048)}"}}"""
        val jsonRenderer = RecordingRenderer { RenderResult.Data(hugeJson) }
        val jsonEntry = support.json(url = "https://example.lk/wp-json/posts/77")
        val jsonRecipe = support.recipe(from = listOf(jsonEntry))
        val jsonRunner = support.runner(renderer = jsonRenderer)

        val jsonRaw = jsonRunner.fetch(jsonRecipe, "test-source", ArticleRef(url = url), Lane.TAP)

        assertEquals(FailureKind.TOO_LARGE, jsonRaw.failure)
        assertEquals("json_too_large", jsonRaw.detail)
        assertTrue(jsonRaw.tried.contains("json:too_large"))
    }

    @Test
    fun `a page failure does not stop another article from succeeding`() {
        val runner = support.runner()
        val recipe = support.recipe(image = ArticleImage(from = emptyList()))
        val huge = RawArticle(
            url = url,
            content = "<html><body>${"A".repeat(PageReducer.MAX_BYTES + 2048)}</body></html>",
            kind = ArticleAs.PAGE
        )
        val good = RawArticle(
            url = url,
            content = support.pageHtml(
                "<p>The second story opened normally after the first one failed.</p>"
            ),
            kind = ArticleAs.PAGE
        )

        val failed = runner.process(recipe, huge)
        val succeeded = runner.process(recipe, good)

        assertTrue(failed is ArticleResult.Failed)
        assertEquals(FailureKind.TOO_LARGE, (failed as ArticleResult.Failed).kind)
        assertTrue(succeeded is ArticleResult.Success)
    }
}
