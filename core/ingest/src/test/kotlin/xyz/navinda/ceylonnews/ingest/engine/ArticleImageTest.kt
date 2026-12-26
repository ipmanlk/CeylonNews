package xyz.navinda.ceylonnews.ingest.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.engine.block.ArticleContentBlock
import xyz.navinda.ceylonnews.ingest.recipe.ArticleAs
import xyz.navinda.ceylonnews.ingest.recipe.ArticleImage
import xyz.navinda.ceylonnews.ingest.recipe.ArticleSource
import xyz.navinda.ceylonnews.ingest.recipe.Embedded
import xyz.navinda.ceylonnews.ingest.recipe.Extractor
import xyz.navinda.ceylonnews.ingest.recipe.ExtractorText
import xyz.navinda.ceylonnews.ingest.recipe.Fetch
import xyz.navinda.ceylonnews.ingest.recipe.ImageReferer
import xyz.navinda.ceylonnews.ingest.recipe.ImageSource
import xyz.navinda.ceylonnews.ingest.recipe.Value
import xyz.navinda.ceylonnews.ingest.recipe.Via

class ArticleImageTest {
    private val support = ArticleTestSupport
    private val url = "https://example.lk/news/42/harbour"

    @Test
    fun `configured leading image wins and repeated hero is removed from body`() {
        val html = support.pageHtml(
            body = """
                <figure>
                  <img src="/media/hero.jpg" alt="Harbour hero" width="1200" height="800">
                  <figcaption>Lead caption</figcaption>
                </figure>
                <p>Late cargo ships waited outside the harbour while the gate was repaired.</p>
                <img src="/media/second.jpg" alt="Second photo" width="800" height="500">
            """.trimIndent(),
            head = """
                <meta property="og:image" content="https://example.lk/media/hero.jpg">
                <meta property="og:image:width" content="1200">
                <meta property="og:image:height" content="800">
            """.trimIndent()
        )
        val card = ImageRef("https://cdn.example.lk/card.jpg", 800, 600)
        val recipe = support.recipe()
        val runner = support.runner()

        val result = runner.process(
            recipe,
            RawArticle(url = url, content = html, image = card, kind = ArticleAs.PAGE)
        )

        assertTrue(result is ArticleResult.Success)
        val success = result as ArticleResult.Success
        assertEquals(ImageRef("https://example.lk/media/hero.jpg", 1200, 800), success.image)
        val imageUrls = success.blocks.filterIsInstance<ArticleContentBlock.Image>().map { it.url }
        assertEquals(listOf("https://example.lk/media/second.jpg"), imageUrls)
        assertFalse(success.bodyHtml.orEmpty().contains("media/hero.jpg"))
    }

    @Test
    fun `reject and min width fall through to the list image and body image`() {
        val rejectedHtml = support.pageHtml(
            body = "<p>Residents inspected the new harbour gate before the evening ferry.</p>",
            head = """<meta property="og:image" content="https://cdn.example.lk/images/logo.png">"""
        )
        val card = ImageRef("https://cdn.example.lk/card.jpg", 800, 600)
        val runner = support.runner()
        val cardRecipe = support.recipe()

        val rejected = runner.process(
            cardRecipe,
            RawArticle(url = url, content = rejectedHtml, image = card, kind = ArticleAs.PAGE)
        )
        assertTrue(rejected is ArticleResult.Success)
        assertEquals(card, (rejected as ArticleResult.Success).image)

        val smallHtml = support.pageHtml(
            body = "<p>Residents inspected the new harbour gate before the evening ferry.</p>",
            head = """
                <meta property="og:image" content="https://cdn.example.lk/small.jpg">
                <meta property="og:image:width" content="40">
                <meta property="og:image:height" content="40">
            """.trimIndent()
        )
        val small = runner.process(
            cardRecipe,
            RawArticle(url = url, content = smallHtml, image = card, kind = ArticleAs.PAGE)
        )
        assertTrue(small is ArticleResult.Success)
        assertEquals(card, (small as ArticleResult.Success).image)

        val bodyHtml = support.pageHtml(
            body = """
                <p>Residents inspected the new harbour gate before the evening ferry.</p>
                <img src="/media/tiny.jpg" alt="Tiny" width="40" height="40">
                <img src="/media/large.jpg" alt="Large" width="600" height="400">
            """.trimIndent()
        )
        val bodyRecipe = support.recipe(
            image = ArticleImage(
                from = listOf(ImageSource.Body),
                minWidth = 200,
                referer = ImageReferer.NONE
            )
        )
        val bodyResult = runner.process(
            bodyRecipe,
            RawArticle(url = url, content = bodyHtml, kind = ArticleAs.PAGE)
        )
        assertTrue(bodyResult is ArticleResult.Success)
        val bodySuccess = bodyResult as ArticleResult.Success
        assertEquals("https://example.lk/media/large.jpg", bodySuccess.image?.url)
        assertNull(bodySuccess.imageReferer)
    }

    @Test
    fun `recipe image order chooses card before og image and body before missing card`() {
        val html = support.pageHtml(
            body = "<p>Residents inspected the new harbour gate before the evening ferry.</p>",
            head = """<meta property="og:image" content="https://cdn.example.lk/og.jpg">"""
        )
        val card = ImageRef("https://cdn.example.lk/card.jpg", 800, 600)
        val cardFirst = ArticleImage(
            from = listOf(
                ImageSource.Card,
                ImageSource.Given(Extractor(meta = "og:image"))
            )
        )
        val runner = support.runner()

        val picked = runner.process(
            support.recipe(image = cardFirst),
            RawArticle(url = url, content = html, image = card, kind = ArticleAs.PAGE)
        )

        assertTrue(picked is ArticleResult.Success)
        assertEquals(card, (picked as ArticleResult.Success).image)

        val noImages = support.pageHtml(
            body = "<p>Residents inspected the new harbour gate before the evening ferry.</p>"
        )
        val listFallback = runner.process(
            support.recipe(),
            RawArticle(url = url, content = noImages, image = card, kind = ArticleAs.PAGE)
        )
        assertTrue(listFallback is ArticleResult.Success)
        assertEquals(card, (listFallback as ArticleResult.Success).image)
    }

    @Test
    fun `image referer mode exposes article site or none`() {
        val html = support.pageHtml(
            body = "<p>Residents inspected the new harbour gate before the evening ferry.</p>",
            head = """<meta property="og:image" content="https://example.lk/media/hero.jpg">"""
        )
        val finalUrl = "https://example.lk/news/42/harbour?from=share"
        val runner = support.runner()
        val cases = listOf(
            ImageReferer.ARTICLE to finalUrl,
            ImageReferer.SITE to "https://example.lk/",
            ImageReferer.NONE to null
        )

        for ((mode, expected) in cases) {
            val recipe = support.recipe(
                image = ArticleImage(from = ArticleImage().from, referer = mode)
            )
            val result = runner.process(
                recipe,
                RawArticle(
                    url = url,
                    finalUrl = finalUrl,
                    content = html,
                    kind = ArticleAs.PAGE
                )
            )
            assertTrue(result is ArticleResult.Success)
            assertEquals(expected, (result as ArticleResult.Success).imageReferer)
        }
    }

    @Test
    fun `direct json image referer uses the story address and inline uses it too`() {
        val payload = "{" +
            "\"title\":{\"rendered\":\"Harbour notice\"}," +
            "\"content\":{\"rendered\":\"<p>Residents inspected the new harbour gate before the evening ferry.</p>\"}}"
        val apiUrl = "https://api.example.lk/wp-json/posts/42"
        val jsonEntry = ArticleSource(
            kind = ArticleAs.JSON,
            fetch = Fetch(url = apiUrl, via = listOf(Via.BROWSER)),
            body = Value.One(Extractor(json = "content.rendered")),
            title = Value.One(Extractor(json = "title.rendered"))
        )
        val recipe = support.recipe(
            from = listOf(jsonEntry),
            image = ArticleImage(from = emptyList(), referer = ImageReferer.ARTICLE)
        )
        val runner = support.runner()

        val jsonResult = runner.process(
            recipe,
            RawArticle(
                url = url,
                finalUrl = apiUrl,
                content = payload,
                kind = ArticleAs.JSON
            )
        )
        assertTrue(jsonResult is ArticleResult.Success)
        assertEquals(url, (jsonResult as ArticleResult.Success).imageReferer)

        val inlineRecipe = support.recipe(
            from = listOf(support.inline()),
            image = ArticleImage(from = emptyList(), referer = ImageReferer.ARTICLE)
        )
        val inlineResult = runner.process(
            inlineRecipe,
            RawArticle(
                url = url,
                finalUrl = "https://other.example.lk/amp/story",
                title = "Harbour update",
                inlineBody = "Residents inspected the new harbour gate before the evening ferry.",
                kind = ArticleAs.INLINE
            )
        )
        assertTrue(inlineResult is ArticleResult.Success)
        assertEquals(url, (inlineResult as ArticleResult.Success).imageReferer)

        val excerptRecipe = support.recipe(
            from = listOf(support.excerpt()),
            image = ArticleImage(from = emptyList(), referer = ImageReferer.ARTICLE)
        )
        val excerptResult = runner.process(
            excerptRecipe,
            RawArticle(
                url = url,
                finalUrl = "https://other.example.lk/amp/story",
                title = "Harbour update",
                excerpt = "Residents inspected the new harbour gate before the evening ferry.",
                kind = ArticleAs.EXCERPT
            )
        )
        assertTrue(excerptResult is ArticleResult.Success)
        assertEquals(url, (excerptResult as ArticleResult.Success).imageReferer)
    }

    @Test
    fun `embedded json image referer uses the page address`() {
        val story = "{" +
            "\"story\":{\"title\":\"Embedded headline\"," +
            "\"body\":\"<p>The embedded body carries the harbour report after the page reduction completes.</p>\"}}"
        val html = support.pageHtml(
            body = "<p>Visible page shell text.</p>",
            head = """<script id="__NEXT_DATA__" type="application/json">$story</script>"""
        )
        val find = Value.One(Extractor(css = "script#__NEXT_DATA__", text = ExtractorText.HTML))
        val entry = ArticleSource(
            kind = ArticleAs.JSON,
            fetch = Fetch(url = "{url}", via = listOf(Via.BROWSER)),
            embedded = Embedded(find = find),
            body = Value.One(Extractor(json = "story.body")),
            title = Value.One(Extractor(json = "story.title"))
        )
        val recipe = support.recipe(
            from = listOf(entry),
            image = ArticleImage(from = emptyList(), referer = ImageReferer.ARTICLE)
        )
        val pageUrl = "https://example.lk/news/42/harbour?amp=1"

        val result = support.runner().process(
            recipe,
            RawArticle(
                url = url,
                finalUrl = pageUrl,
                content = html,
                kind = ArticleAs.JSON
            )
        )

        assertTrue(result is ArticleResult.Success)
        assertEquals(pageUrl, (result as ArticleResult.Success).imageReferer)
    }
}
