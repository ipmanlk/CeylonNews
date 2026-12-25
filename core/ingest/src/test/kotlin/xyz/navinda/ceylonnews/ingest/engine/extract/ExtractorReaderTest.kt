package xyz.navinda.ceylonnews.ingest.engine.extract

import kotlinx.serialization.json.Json
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.recipe.Extractor
import xyz.navinda.ceylonnews.ingest.recipe.ExtractorText
import xyz.navinda.ceylonnews.ingest.recipe.RecipePattern
import xyz.navinda.ceylonnews.ingest.recipe.Replacement
import xyz.navinda.ceylonnews.ingest.recipe.Value

class ExtractorReaderTest {
    private fun read(extractor: Extractor, source: ExtractionSource): String? =
        ExtractorReader.read(Value.One(extractor), source)

    private fun read(value: Value, source: ExtractionSource): String? =
        ExtractorReader.read(value, source)

    private fun jsonSource(text: String): ExtractionSource =
        ExtractionSource.ofJson(Json.parseToJsonElement(text))

    @Test
    fun `css reads all text, own text and inner html`() {
        val source = ExtractionSource.ofPage(
            """<div class="card"><span class="label">Label</span> Body text</div>"""
        )

        assertEquals("Label Body text", read(Extractor(css = ".card"), source))
        assertEquals(
            "Body text",
            read(Extractor(css = ".card", text = ExtractorText.OWN), source)
        )
        assertEquals(
            """<span class="label">Label</span> Body text""",
            read(Extractor(css = ".card", text = ExtractorText.HTML), source)
        )
    }

    @Test
    fun `css reads an attribute and skips an empty attribute`() {
        val html = """
            <div class="card">
              <time class="stamp"></time>
              <time class="stamp" datetime="2026-12-25T05:00:00+05:30">25 December</time>
            </div>
        """.trimIndent()
        val page = Jsoup.parse(html, "https://example.lk/news/42/story")
        val card = requireNotNull(page.selectFirst(".card"))
        val source = ExtractionSource.ofCard(page, card, "https://example.lk/news/42/story")

        assertEquals(
            "2026-12-25T05:00:00+05:30",
            read(Extractor(css = ".stamp", attr = "datetime"), source)
        )
        assertEquals("25 December", read(Extractor(css = ".stamp"), source))
    }

    @Test
    fun `css reads the card itself`() {
        val page = Jsoup.parse("""<a class="story" href="/news/42">Story</a>""")
        val card = requireNotNull(page.selectFirst("a.story"))
        val source = ExtractionSource.ofCard(page, card)

        assertEquals(
            "/news/42",
            read(Extractor(css = ":self", attr = "href"), source)
        )
    }

    @Test
    fun `all joins every match with a line break`() {
        val source = ExtractionSource.ofPage(
            """<ul><li class="tag">one</li><li class="tag">two</li></ul>"""
        )

        assertEquals("one\ntwo", read(Extractor(css = ".tag", all = true), source))
        assertEquals("one", read(Extractor(css = ".tag"), source))
    }

    @Test
    fun `meta reads property, name and itemprop`() {
        val source = ExtractionSource.ofPage(
            """
            <meta property="og:title" content="Meta title">
            <meta name="datePublished" content="2026-12-25T05:00:00Z">
            <meta itemprop="image" content="https://cdn.example.lk/photo.jpg">
            """.trimIndent()
        )

        assertEquals("Meta title", read(Extractor(meta = "og:title"), source))
        assertEquals("2026-12-25T05:00:00Z", read(Extractor(meta = "datePublished"), source))
        assertEquals(
            "https://cdn.example.lk/photo.jpg",
            read(Extractor(meta = "image"), source)
        )
    }

    @Test
    fun `xml reads prefixed names and attributes`() {
        val source = ExtractionSource.ofPage(
            """
            <rss xmlns:dc="http://purl.org/dc/elements/1.1/"
                 xmlns:media="http://search.yahoo.com/mrss/">
              <channel>
                <item>
                  <title>First story</title>
                  <dc:date>2026-12-25T05:00:00Z</dc:date>
                  <media:thumbnail url="https://cdn.example.lk/one.jpg"/>
                </item>
                <item>
                  <title>Second story</title>
                  <dc:date>2026-12-24T05:00:00Z</dc:date>
                </item>
              </channel>
            </rss>
            """.trimIndent()
        )

        assertEquals("2026-12-25T05:00:00Z", read(Extractor(xml = "dc:date"), source))
        assertEquals(
            "https://cdn.example.lk/one.jpg",
            read(Extractor(xml = "media:thumbnail", attr = "url"), source)
        )
        assertEquals("First story", read(Extractor(xml = "title"), source))
        assertEquals(
            "First story\nSecond story",
            read(Extractor(xml = "title", all = true), source)
        )
    }

    @Test
    fun `url reads group one or the whole match`() {
        val source = ExtractionSource.ofPage("", "https://example.lk/news/4212/story.html")

        assertEquals("4212", read(Extractor(url = RecipePattern("/news/(\\d+)/")), source))
        assertEquals(
            "/news/4212/",
            read(Extractor(url = RecipePattern("/news/\\d+/")), source)
        )
        assertNull(read(Extractor(url = RecipePattern("/video/")), source))
    }

    @Test
    fun `const gives its trimmed text`() {
        val source = ExtractionSource.ofText("ignored")

        assertEquals("fixed", read(Extractor(constant = "  fixed  "), source))
        assertNull(read(Extractor(constant = "   "), source))
    }

    @Test
    fun `a list of values gives the first one that has something`() {
        val source = ExtractionSource.ofPage(
            """<meta property="og:title" content="Fallback title">"""
        )
        val value = Value.Many(
            listOf(
                Extractor(css = ".missing"),
                Extractor(meta = "og:title")
            )
        )

        assertEquals("Fallback title", read(value, source))
    }

    @Test
    fun `json reads keys, indexes, entries and keys with a colon`() {
        val source = jsonSource(
            """
            [
              {
                "id": 1201,
                "title": {"rendered": "First story"},
                "_embedded": {
                  "wp:featuredmedia": [
                    {"source_url": "https://cdn.example.lk/featured.jpg"}
                  ]
                }
              }
            ]
            """.trimIndent()
        )

        assertEquals("First story", read(Extractor(json = "[0].title.rendered"), source))
        assertEquals(
            "https://cdn.example.lk/featured.jpg",
            read(Extractor(json = "[0]._embedded['wp:featuredmedia'][0].source_url"), source)
        )
        assertEquals(
            "https://cdn.example.lk/featured.jpg",
            read(Extractor(json = "[0]._embedded.wp:featuredmedia[0].source_url"), source)
        )
        assertEquals("1201", read(Extractor(json = "[0].id"), source))
        assertEquals(1, extractAll(Extractor(json = "[*]"), source).size)
    }

    @Test
    fun `json booleans and null are nothing while numbers become text`() {
        val source = jsonSource("""{"count": 7, "flag": true, "empty": null, "label": "text"}""")

        assertEquals("7", read(Extractor(json = "count"), source))
        assertEquals("text", read(Extractor(json = "label"), source))
        assertNull(read(Extractor(json = "flag"), source))
        assertNull(read(Extractor(json = "empty"), source))
    }

    @Test
    fun `an empty json path is the whole value`() {
        val source = jsonSource("""{"label":"text"}""")

        assertEquals("""{"label":"text"}""", read(Extractor(json = ""), source))
    }

    @Test
    fun `then reads the result as json`() {
        val source = ExtractionSource.ofPage(
            """<script id="data" type="application/json">{"headline":"Read again"}</script>"""
        )
        val extractor = Extractor(
            css = "script#data",
            text = ExtractorText.HTML,
            then = Value.One(Extractor(json = "headline"))
        )

        assertEquals("Read again", read(extractor, source))
    }

    @Test
    fun `then reads the result as html`() {
        val source = ExtractionSource.ofPage(
            """<div class="outer"><div class="inner">Nested</div></div>"""
        )
        val extractor = Extractor(
            css = ".outer",
            text = ExtractorText.HTML,
            then = Value.One(Extractor(css = ".inner"))
        )

        assertEquals("Nested", read(extractor, source))
    }

    @Test
    fun `match keeps group one, the whole match, or nothing`() {
        val source = ExtractionSource.ofText("story-4212.html")

        assertEquals("4212", read(Extractor(match = RecipePattern("(\\d+)")), source))
        assertEquals("4212", read(Extractor(match = RecipePattern("\\d{4}")), source))
        assertNull(read(Extractor(match = RecipePattern("missing")), source))
    }

    @Test
    fun `replace runs every match and keeps group one`() {
        val source = ExtractionSource.ofText("IDs 42 and 7")

        assertEquals(
            "IDs #42 and #7",
            read(
                Extractor(replace = listOf(Replacement(RecipePattern("(\\d+)"), "#\$1"))),
                source
            )
        )
    }

    @Test
    fun `match runs before replace`() {
        val source = ExtractionSource.ofText("story-4212.html")

        assertEquals(
            "2421",
            read(
                Extractor(
                    match = RecipePattern("(\\d+)"),
                    replace = listOf(Replacement(RecipePattern("(\\d)(\\d)"), "\$2\$1"))
                ),
                source
            )
        )
    }

    @Test
    fun `ld picks the article and ignores related stories`() {
        val source = ExtractionSource.ofPage(
            """
            <script type="application/ld+json">
            {
              "@context": "https://schema.org",
              "@graph": [
                {"@type": "WebSite", "name": "Example News"},
                {
                  "@type": "ItemList",
                  "itemListElement": [
                    {"@type": "ListItem", "item": {
                      "@type": "NewsArticle", "headline": "Related story",
                      "datePublished": "2026-12-20T05:00:00Z"}}
                  ]
                },
                {
                  "@type": ["NewsArticle", "OpinionArticle"],
                  "headline": "The main story",
                  "datePublished": "2026-12-25T05:00:00Z",
                  "url": "https://example.lk/news/42/story"
                }
              ]
            }
            </script>
            """.trimIndent(),
            "https://example.lk/news/42/story"
        )

        assertEquals("The main story", read(Extractor(ld = "headline"), source))
        assertEquals("2026-12-25T05:00:00Z", read(Extractor(ld = "datePublished"), source))
    }

    @Test
    fun `ld prefers the article whose address is the page`() {
        val source = ExtractionSource.ofPage(
            """
            <script type="application/ld+json">
            {"@type":"NewsArticle","headline":"Related story",
             "url":"https://example.lk/news/99/related"}
            </script>
            <script type="application/ld+json">
            {"@type":"BlogPosting","headline":"Main story",
             "mainEntityOfPage":{"@id":"https://example.lk/news/42/story"}}
            </script>
            """.trimIndent(),
            "https://example.lk/news/42/story"
        )

        assertEquals("Main story", read(Extractor(ld = "headline"), source))
    }

    @Test
    fun `readable reads the main text and leaves navigation out`() {
        val source = ExtractionSource.ofPage(
            """
            <html><body>
              <nav><a href="/">Home</a><a href="/news">News</a></nav>
              <article>
                <h1>A headline for the page</h1>
                <p>The first paragraph carries the story in two clear sentences.
                   It says exactly what happened and who said it.</p>
                <p>The second paragraph adds the details that the first one leaves out.
                   It also explains what happens next for the people involved.</p>
              </article>
              <footer>Copyright notice</footer>
            </body></html>
            """.trimIndent(),
            "https://example.lk/news/42/story"
        )

        val text = read(Extractor(readable = true), source)

        assertTrue(text.orEmpty().contains("The first paragraph"))
        assertTrue(text.orEmpty().contains("The second paragraph"))
        assertTrue(!text.orEmpty().contains("Copyright notice"))
    }

    @Test
    fun `ld reads only the page article once one matches`() {
        val source = ExtractionSource.ofPage(
            """
            <script type="application/ld+json">
            {"@type":"NewsArticle","headline":"Related story",
             "datePublished":"2026-12-20T05:00:00Z",
             "url":"https://example.lk/news/99/related"}
            </script>
            <script type="application/ld+json">
            {"@type":"NewsArticle","headline":"Main story",
             "url":"https://example.lk/news/42/story"}
            </script>
            """.trimIndent(),
            "https://example.lk/news/42/story"
        )

        assertEquals("Main story", read(Extractor(ld = "headline"), source))
        assertNull(read(Extractor(ld = "datePublished"), source))
    }

    @Test
    fun `ld reads only the first article when none matches the page`() {
        val source = ExtractionSource.ofPage(
            """
            <script type="application/ld+json">
            {"@type":"NewsArticle","headline":"First article",
             "url":"https://example.lk/news/99/related"}
            </script>
            <script type="application/ld+json">
            {"@type":"NewsArticle","headline":"Second article",
             "datePublished":"2026-12-20T05:00:00Z",
             "url":"https://example.lk/news/98/other"}
            </script>
            """.trimIndent()
        )

        assertEquals("First article", read(Extractor(ld = "headline"), source))
        assertNull(read(Extractor(ld = "datePublished"), source))
    }

    @Test
    fun `text is made when asked for, not when the source is built`() {
        val page = Jsoup.parse("""<div class="card"><p>First</p></div>""")
        val card = requireNotNull(page.selectFirst(".card"))
        val source = ExtractionSource.ofCard(page, card)

        card.appendElement("p").text("Added later")

        assertTrue(source.text.contains("Added later"))
    }

    @Test
    fun `xml reads from an already parsed feed`() {
        val source = ExtractionSource.ofXml(
            """
            <rss xmlns:dc="http://purl.org/dc/elements/1.1/"
                 xmlns:media="http://search.yahoo.com/mrss/">
              <channel>
                <item>
                  <title>First story</title>
                  <dc:date>2026-12-25T05:00:00Z</dc:date>
                  <media:thumbnail url="https://cdn.example.lk/one.jpg"/>
                </item>
              </channel>
            </rss>
            """.trimIndent()
        )

        assertEquals("2026-12-25T05:00:00Z", read(Extractor(xml = "dc:date"), source))
        assertEquals(
            "https://cdn.example.lk/one.jpg",
            read(Extractor(xml = "media:thumbnail", attr = "url"), source)
        )
    }

    @Test
    fun `xml reads inside an already parsed item`() {
        val feed = Jsoup.parse(
            """
            <rss xmlns:dc="http://purl.org/dc/elements/1.1/">
              <channel>
                <item>
                  <title>First story</title>
                  <dc:date>2026-12-25T05:00:00Z</dc:date>
                </item>
              </channel>
            </rss>
            """.trimIndent(),
            "",
            org.jsoup.parser.Parser.xmlParser()
        )
        val item = requireNotNull(feed.getElementsByTag("item").firstOrNull())
        val source = ExtractionSource.ofXmlElement(item, "https://example.lk/news/one")

        assertEquals("2026-12-25T05:00:00Z", read(Extractor(xml = "dc:date"), source))
        assertEquals("First story", read(Extractor(xml = "title"), source))
    }

    @Test
    fun `broken input gives nothing and never throws`() {
        val page = ExtractionSource.ofPage("<p>Text</p>", "https://example.lk/news/42")
        val json = jsonSource("""{"items":[1,2]}""")

        assertNull(read(Extractor(css = "div["), page))
        assertNull(read(Extractor(css = ".missing"), page))
        assertNull(read(Extractor(json = "items[?"), json))
        assertNull(read(Extractor(json = "missing.key"), json))
        assertNull(read(Extractor(json = "items.0"), json))
        assertNull(read(Extractor(json = "label"), page))
        assertNull(read(Extractor(css = "p"), json))
        assertNull(read(Extractor(match = RecipePattern("(")), page))
        assertNull(read(Extractor(xml = "channel", match = RecipePattern("(")), page))
        assertNull(read(Extractor(readable = true), ExtractionSource.ofText("plain text")))
        assertNull(read(Extractor(css = ":self"), page))
    }

    private fun extractAll(extractor: Extractor, source: ExtractionSource): List<String> =
        ExtractorReader.readAll(Value.One(extractor), source)
}
