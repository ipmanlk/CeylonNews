package xyz.navinda.ceylonnews.ingest.engine

import java.time.Instant
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.engine.block.ArticleContentBlock
import xyz.navinda.ceylonnews.ingest.recipe.Article
import xyz.navinda.ceylonnews.ingest.recipe.ArticleAs
import xyz.navinda.ceylonnews.ingest.recipe.ArticleImage
import xyz.navinda.ceylonnews.ingest.recipe.ArticleSource
import xyz.navinda.ceylonnews.ingest.recipe.Check
import xyz.navinda.ceylonnews.ingest.recipe.CheckField
import xyz.navinda.ceylonnews.ingest.recipe.Extractor
import xyz.navinda.ceylonnews.ingest.recipe.Fetch
import xyz.navinda.ceylonnews.ingest.recipe.Quality
import xyz.navinda.ceylonnews.ingest.recipe.QualityOverride
import xyz.navinda.ceylonnews.ingest.recipe.Value
import xyz.navinda.ceylonnews.ingest.recipe.Via

class ArticleRunnerTest {
    private val support = ArticleTestSupport
    private val url = "https://example.lk/news/42/harbour"

    @Test
    fun `page article reads title dates body blocks and language`() {
        val body = """
            <p>The harbour reopened on Friday morning after three days of repairs.</p>
            <h2>What changed</h2>
            <p>Crews replaced the damaged gate and tested every warning light.</p>
        """.trimIndent()
        val html = support.pageHtml(body)
        val recipe = support.recipe()
        val runner = support.runner()

        val result = runner.process(
            recipe,
            RawArticle(url = url, content = html, kind = ArticleAs.PAGE)
        )

        assertTrue(result is ArticleResult.Success)
        val success = result as ArticleResult.Success
        assertEquals("Invented report on the harbour", success.title)
        assertEquals(Instant.parse("2026-12-04T03:00:00Z"), success.published?.at)
        assertEquals(Instant.parse("2026-12-04T03:30:00Z"), success.updated?.at)
        assertEquals(ArticleAs.PAGE, success.source)
        assertEquals("en", success.textLanguage)
        assertEquals(url, success.imageReferer)
        assertTrue(success.text.contains("reopened on Friday"))
        assertTrue(success.blocks.any { it is ArticleContentBlock.Heading })
        assertNotNull(success.bodyHtml)
    }

    @Test
    fun `direct json article reads entry fields and body`() {
        val body = "<p>The eastern line resumed service with a new timetable for commuters.</p>"
        val payload = """
            {
              "title": { "rendered": "Eastern line resumes after repairs" },
              "content": { "rendered": ${JsonPrimitive(body)} },
              "date": "2026-12-04T10:15:00+05:30",
              "modified": "2026-12-04T11:00:00+05:30"
            }
        """.trimIndent()
        val entry = ArticleSource(
            kind = ArticleAs.JSON,
            fetch = Fetch(
                url = "https://example.lk/wp-json/posts/{ref}",
                via = listOf(Via.BROWSER)
            ),
            body = Value.One(Extractor(json = "content.rendered")),
            title = Value.One(Extractor(json = "title.rendered")),
            published = Value.One(Extractor(json = "date")),
            updated = Value.One(Extractor(json = "modified"))
        )
        val recipe = support.recipe(from = listOf(entry))
        val runner = support.runner()
        val listTime = ParsedTime(
            at = Instant.parse("2026-12-04T01:00:00Z"),
            precision = TimePrecision.HOUR,
            source = TimeSource.LIST,
            confidence = 80
        )

        val result = runner.process(
            recipe,
            RawArticle(
                url = url,
                title = "List headline",
                time = listTime,
                content = payload,
                kind = ArticleAs.JSON
            )
        )

        assertTrue(result is ArticleResult.Success)
        val success = result as ArticleResult.Success
        assertEquals("Eastern line resumes after repairs", success.title)
        assertEquals(Instant.parse("2026-12-04T04:45:00Z"), success.published?.at)
        assertEquals(Instant.parse("2026-12-04T05:30:00Z"), success.updated?.at)
        assertEquals(ArticleAs.JSON, success.source)
        assertEquals("en", success.textLanguage)
        assertTrue(success.text.contains("eastern line resumed"))
    }

    @Test
    fun `inline article uses the list body title image and time`() {
        val listTime = ParsedTime(
            at = Instant.parse("2026-12-04T03:15:00Z"),
            precision = TimePrecision.EXACT,
            source = TimeSource.LIST,
            confidence = 90
        )
        val listImage = ImageRef("https://cdn.example.lk/list-photo.jpg", 800, 450)
        val recipe = support.recipe(
            from = listOf(support.inline()),
            quality = Quality(minCharsSelected = 60)
        )
        val runner = support.runner()

        val result = runner.process(
            recipe,
            RawArticle(
                url = url,
                title = "Inline story from the list",
                time = listTime,
                image = listImage,
                inlineBody = "<p>Residents lined the street as the new bus service arrived " +
                    "and carried passengers across town.</p>",
                kind = ArticleAs.INLINE
            )
        )

        assertTrue(result is ArticleResult.Success)
        val success = result as ArticleResult.Success
        assertEquals("Inline story from the list", success.title)
        assertEquals(listTime, success.published)
        assertNull(success.updated)
        assertEquals(listImage, success.image)
        assertEquals(ArticleAs.INLINE, success.source)
        assertEquals(url, success.imageReferer)
        assertTrue(success.text.contains("new bus service"))
    }

    @Test
    fun `excerpt entry returns the list excerpt with a source excerpt`() {
        val recipe = support.recipe(from = listOf(support.excerpt()))
        val runner = support.runner()

        val result = runner.process(
            recipe,
            RawArticle(
                url = url,
                title = "Excerpt headline",
                excerpt = "A short list excerpt sent with the story card.",
                kind = ArticleAs.EXCERPT
            )
        )

        assertTrue(result is ArticleResult.Success)
        val success = result as ArticleResult.Success
        assertEquals(ArticleAs.EXCERPT, success.source)
        assertEquals("Excerpt headline", success.title)
        assertEquals("A short list excerpt sent with the story card.", success.text)
    }

    @Test
    fun `gallery keeps captions and every image`() {
        val body = """
            <p>The exhibition gathered portraits from artists across the island.</p>
            <div class="gallery">
              <figure>
                <img src="/media/portrait-one.jpg" alt="First portrait" width="900" height="600">
                <figcaption>First portrait caption</figcaption>
              </figure>
              <figure>
                <img src="/media/portrait-two.jpg" alt="Second portrait" width="900" height="600">
                <figcaption>Second portrait caption</figcaption>
              </figure>
              <figure>
                <img src="/media/portrait-three.jpg" alt="Third portrait" width="900" height="600">
                <figcaption>Third portrait caption</figcaption>
              </figure>
            </div>
        """.trimIndent()
        val recipe = support.recipe(image = ArticleImage(from = emptyList()))
        val runner = support.runner()

        val result = runner.process(
            recipe,
            RawArticle(url = url, content = support.pageHtml(body), kind = ArticleAs.PAGE)
        )

        assertTrue(result is ArticleResult.Success)
        val images = (result as ArticleResult.Success).blocks
            .filterIsInstance<ArticleContentBlock.Image>()
        assertEquals(3, images.size)
        assertEquals(
            listOf(
                "https://example.lk/media/portrait-one.jpg",
                "https://example.lk/media/portrait-two.jpg",
                "https://example.lk/media/portrait-three.jpg"
            ),
            images.map { it.url }
        )
        assertEquals("Second portrait caption", images[1].caption?.joinToString(" ") { it.text })
    }

    @Test
    fun `video iframe becomes a youtube embed block`() {
        val body = """
            <p>Watch the harbour ceremony recorded by the newsroom camera crew.</p>
            <iframe src="https://www.youtube.com/embed/abc12345678"
                title="Harbour ceremony"></iframe>
        """.trimIndent()
        val recipe = support.recipe(image = ArticleImage(from = emptyList()))
        val runner = support.runner()

        val result = runner.process(
            recipe,
            RawArticle(url = url, content = support.pageHtml(body), kind = ArticleAs.PAGE)
        )

        assertTrue(result is ArticleResult.Success)
        val embed = (result as ArticleResult.Success).blocks
            .filterIsInstance<ArticleContentBlock.Embed>()
            .single()
        assertEquals("youtube", embed.provider)
        assertEquals("https://www.youtube.com/watch?v=abc12345678", embed.url)
        assertEquals("Harbour ceremony", embed.title)
    }

    @Test
    fun `table keeps header and row cells as a table block`() {
        val body = """
            <p>The port authority published the weekly arrival figures for the harbour.</p>
            <table>
              <thead><tr><th>Port</th><th>Arrivals</th></tr></thead>
              <tbody>
                <tr><td>Colombo</td><td>Twelve</td></tr>
                <tr><td>Galle</td><td>Five</td></tr>
              </tbody>
            </table>
        """.trimIndent()
        val recipe = support.recipe(image = ArticleImage(from = emptyList()))
        val runner = support.runner()

        val result = runner.process(
            recipe,
            RawArticle(url = url, content = support.pageHtml(body), kind = ArticleAs.PAGE)
        )

        assertTrue(result is ArticleResult.Success)
        val table = (result as ArticleResult.Success).blocks
            .filterIsInstance<ArticleContentBlock.Table>()
            .single()
        assertEquals(
            listOf("Port", "Arrivals"),
            table.header?.flatten()?.map { it.text }
        )
        assertEquals(
            listOf("Colombo", "Twelve"),
            table.rows.first().flatten().map { it.text }
        )
    }

    @Test
    fun `double breaks inside and between paragraphs become separate blocks`() {
        val body = """
            <div>
              First short paragraph.<br><br>
              Second short paragraph.
            </div>
            <p>Single break line.<br>Joins the same paragraph.</p>
            <p>Third pair before.<br><br>Fourth pair after.</p>
        """.trimIndent()
        val recipe = support.recipe(image = ArticleImage(from = emptyList()))
        val runner = support.runner()

        val result = runner.process(
            recipe,
            RawArticle(url = url, content = support.pageHtml(body), kind = ArticleAs.PAGE)
        )

        assertTrue(result is ArticleResult.Success)
        val paragraphs = (result as ArticleResult.Success).blocks
            .filterIsInstance<ArticleContentBlock.Paragraph>()
            .map { block -> block.spans.joinToString("") { it.text } }
        assertTrue(paragraphs.any { it.contains("First short paragraph.") })
        assertTrue(paragraphs.any { it.contains("Second short paragraph.") })
        assertTrue(
            paragraphs.any {
                it.contains("Single break line.") && it.contains("Joins the same paragraph.")
            }
        )
        assertTrue(paragraphs.any { it.contains("Third pair before.") })
        assertTrue(paragraphs.any { it.contains("Fourth pair after.") })
        assertFalse(
            paragraphs.any {
                it.contains("Third pair before.") && it.contains("Fourth pair after.")
            }
        )
    }

    @Test
    fun `lazy and noscript images are promoted before cleaning`() {
        val body = """
            <p>Readers shared photographs of the flooded road and the repaired bridge.</p>
            <img data-src="/media/lazy-photo.jpg" alt="Lazy photo" width="640" height="420">
            <noscript>
              <img src="/media/noscript-photo.jpg" alt="Noscript photo" width="640" height="420">
            </noscript>
            <picture>
              <source srcset="/media/picture-photo.jpg 800w">
              <img alt="Picture photo" width="640" height="420">
            </picture>
        """.trimIndent()
        val recipe = support.recipe(image = ArticleImage(from = emptyList()))
        val runner = support.runner()

        val result = runner.process(
            recipe,
            RawArticle(url = url, content = support.pageHtml(body), kind = ArticleAs.PAGE)
        )

        assertTrue(result is ArticleResult.Success)
        val success = result as ArticleResult.Success
        val urls = success.blocks
            .filterIsInstance<ArticleContentBlock.Image>()
            .map { it.url }
        assertEquals(
            listOf(
                "https://example.lk/media/lazy-photo.jpg",
                "https://example.lk/media/noscript-photo.jpg",
                "https://example.lk/media/picture-photo.jpg"
            ),
            urls
        )
        assertFalse(success.bodyHtml.orEmpty().contains("data-src"))
    }

    @Test
    fun `sinhala and tamil pages report detected script without changing recipe language`() {
        val sinhalaBody = """
            <p>මෙය පරීක්ෂණාත්මක පුවත් වාර්තාවකි. වරාය නැවත විවෘත කරන ලදී.
            කාර්ය මණ්ඩලය නව දොරටුව සවි කර පරීක්ෂා කළේය.</p>
        """.trimIndent()
        val tamilBody = """
            <p>இது ஒரு சோதனை செய்தி அறிக்கை. துறைமுகம் மீண்டும் திறக்கப்பட்டது.
            பணியாளர்கள் புதிய வாயிலைப் பொருத்தி சோதித்தனர்.</p>
        """.trimIndent()
        val sinhalaRecipe = support.recipe(words = "si")
        val tamilRecipe = support.recipe(words = "ta")
        val runner = support.runner()

        val sinhala = runner.process(
            sinhalaRecipe,
            RawArticle(
                url = url,
                content = support.pageHtml(sinhalaBody, title = "වරාය පුවත"),
                kind = ArticleAs.PAGE
            )
        )
        val tamil = runner.process(
            tamilRecipe,
            RawArticle(
                url = url,
                content = support.pageHtml(tamilBody, title = "துறைமுக செய்தி"),
                kind = ArticleAs.PAGE
            )
        )

        assertTrue(sinhala is ArticleResult.Success)
        assertTrue(tamil is ArticleResult.Success)
        assertEquals("si", (sinhala as ArticleResult.Success).textLanguage)
        assertEquals("ta", (tamil as ArticleResult.Success).textLanguage)
        assertEquals("si", sinhalaRecipe.words)
        assertEquals("ta", tamilRecipe.words)
    }

    @Test
    fun `failed checks move to the next entry and a page-only failure reports checks failed`() {
        val blockedBody = """
            <p>This sponsored report describes the harbour reopening after repairs.</p>
            <p>Crews replaced the damaged gate and tested every warning light.</p>
        """.trimIndent()
        val checks = listOf(Check(field = CheckField.BODY, notContains = "sponsored"))
        val recipe = support.recipe(
            from = listOf(support.page(), support.excerpt()),
            image = ArticleImage(from = emptyList()),
            checks = checks
        )
        val runner = support.runner()

        val fallback = runner.process(
            recipe,
            RawArticle(
                url = url,
                title = "Harbour report",
                content = support.pageHtml(blockedBody),
                excerpt = "A clean excerpt without the blocked word.",
                kind = null
            )
        )

        assertTrue(fallback is ArticleResult.Success)
        assertEquals(ArticleAs.EXCERPT, (fallback as ArticleResult.Success).source)

        val pageOnly = support.recipe(
            image = ArticleImage(from = emptyList()),
            checks = checks
        )
        val failed = runner.process(
            pageOnly,
            RawArticle(url = url, content = support.pageHtml(blockedBody), kind = ArticleAs.PAGE)
        )

        assertTrue(failed is ArticleResult.Failed)
        val failure = failed as ArticleResult.Failed
        assertEquals(FailureKind.CHECKS_FAILED, failure.kind)
        assertEquals("checks_failed", failure.detail)
        assertTrue(failure.tried.contains("page:checks_failed"))
    }

    @Test
    fun `entry clean and quality overrides merge over article values`() {
        val body = """
            <p>The short notice says the ferry will leave at noon from the old jetty.</p>
            <div class="drop-me">This block is removed by the entry clean rule.</div>
        """.trimIndent()
        val entry = ArticleSource(
            kind = ArticleAs.PAGE,
            fetch = Fetch(url = "{url}", via = listOf(Via.BROWSER)),
            clean = xyz.navinda.ceylonnews.ingest.recipe.CleanOverride(
                remove = listOf(".drop-me")
            ),
            quality = QualityOverride(minCharsSelected = 10)
        )
        val recipe = support.recipe(
            from = listOf(entry),
            image = ArticleImage(from = emptyList()),
            clean = support.PLAIN.copy(remove = emptyList()),
            quality = Quality(minCharsSelected = 500)
        )
        val runner = support.runner()

        val result = runner.process(
            recipe,
            RawArticle(url = url, content = support.pageHtml(body), kind = ArticleAs.PAGE)
        )

        assertTrue(result is ArticleResult.Success)
        val success = result as ArticleResult.Success
        assertFalse(success.text.contains("drop-me"))
        assertTrue(success.text.contains("ferry will leave"))
    }

    @Test
    fun `stored kind ignores a stale entry index`() {
        val html = support.pageHtml(
            body = "<p>Residents inspected the new harbour gate before the evening ferry.</p>"
        )
        val recipe = support.recipe(
            from = listOf(support.page(), support.json(), support.excerpt()),
            image = ArticleImage(from = emptyList())
        )

        val result = support.runner().process(
            recipe,
            RawArticle(
                url = url,
                content = html,
                kind = ArticleAs.PAGE,
                entryIndex = 1
            )
        )

        assertTrue(result is ArticleResult.Success)
        assertEquals(ArticleAs.PAGE, (result as ArticleResult.Success).source)
    }

    @Test
    fun `stored kind walks other matching entries and inline fallback`() {
        val html = support.pageHtml(
            body = "<p>Residents inspected the new harbour gate before the evening ferry.</p>"
        )
        val missingPage = ArticleSource(
            kind = ArticleAs.PAGE,
            fetch = Fetch(url = "{url}", via = listOf(Via.BROWSER)),
            body = Value.One(Extractor(css = ".missing"))
        )
        val twoPages = support.recipe(
            from = listOf(missingPage, support.page(), support.inline()),
            image = ArticleImage(from = emptyList())
        )
        val runner = support.runner()

        val secondPage = runner.process(
            twoPages,
            RawArticle(url = url, content = html, kind = ArticleAs.PAGE, entryIndex = 0)
        )
        assertTrue(secondPage is ArticleResult.Success)
        assertEquals(ArticleAs.PAGE, (secondPage as ArticleResult.Success).source)

        val inlineFallback = support.recipe(
            from = listOf(missingPage, support.inline()),
            image = ArticleImage(from = emptyList())
        )
        val inline = runner.process(
            inlineFallback,
            RawArticle(
                url = url,
                title = "Harbour update",
                content = html,
                inlineBody = "Residents inspected the new harbour gate before the evening ferry.",
                kind = ArticleAs.PAGE,
                entryIndex = 0
            )
        )
        assertTrue(inline is ArticleResult.Success)
        assertEquals(ArticleAs.INLINE, (inline as ArticleResult.Success).source)
    }

    @Test
    fun `missing stored kind asks for a refetch and keeps tried`() {
        val html = support.pageHtml(
            body = "<p>Residents inspected the new harbour gate before the evening ferry.</p>"
        )
        val tried = listOf("page:network", "json:no_ref")
        val recipe = support.recipe(
            from = listOf(support.page()),
            image = ArticleImage(from = emptyList())
        )

        val result = support.runner().process(
            recipe,
            RawArticle(
                url = url,
                content = html,
                kind = ArticleAs.JSON,
                tried = tried
            )
        )

        assertTrue(result is ArticleResult.Failed)
        val failure = result as ArticleResult.Failed
        assertEquals(FailureKind.REFETCH, failure.kind)
        assertEquals("recipe_changed", failure.detail)
        assertEquals(tried, failure.tried)
    }

    @Test
    fun `process fallback success keeps the first failure and tried order`() {
        val recipe = support.recipe(
            from = listOf(support.page(), support.excerpt()),
            image = ArticleImage(from = emptyList())
        )

        val result = support.runner().process(
            recipe,
            RawArticle(
                url = url,
                title = "Harbour update",
                excerpt = "Clean excerpt about the harbour reopening after repairs.",
                tried = listOf("old:keep")
            )
        )

        assertTrue(result is ArticleResult.Success)
        val success = result as ArticleResult.Success
        assertEquals(ArticleAs.EXCERPT, success.source)
        assertEquals(FailureKind.NO_BODY, success.failure)
        assertEquals(listOf("old:keep", "page:no_body"), success.tried)
    }

    @Test
    fun `clean failure rejects only that body candidate`() {
        val removed = "removed words ".repeat(80)
        val body = """
            <div class="noisy">
              <p>Short kept line.</p>
              <div class="drop">$removed</div>
            </div>
            <div class="good">
              <p>The harbour report survives the noisy first candidate and continues.</p>
            </div>
        """.trimIndent()
        val entry = ArticleSource(
            kind = ArticleAs.PAGE,
            fetch = Fetch(url = "{url}", via = listOf(Via.BROWSER)),
            body = Value.Many(
                listOf(
                    Extractor(css = ".noisy"),
                    Extractor(css = ".good")
                )
            )
        )
        val recipe = support.recipe(
            from = listOf(entry),
            image = ArticleImage(from = emptyList()),
            clean = support.PLAIN.copy(remove = listOf(".drop"))
        )

        val result = support.runner().process(
            recipe,
            RawArticle(url = url, content = support.pageHtml(body), kind = ArticleAs.PAGE)
        )

        assertTrue(result is ArticleResult.Success)
        val success = result as ArticleResult.Success
        assertTrue(success.text.contains("survives the noisy first candidate"))
    }
}
