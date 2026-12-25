package xyz.navinda.ceylonnews.ingest.engine.extract

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.recipe.Embedded
import xyz.navinda.ceylonnews.ingest.recipe.EmbeddedDecode
import xyz.navinda.ceylonnews.ingest.recipe.Extractor
import xyz.navinda.ceylonnews.ingest.recipe.ExtractorText
import xyz.navinda.ceylonnews.ingest.recipe.RecipePattern
import xyz.navinda.ceylonnews.ingest.recipe.Replacement
import xyz.navinda.ceylonnews.ingest.recipe.Value

class ValueSamplesTest {
    private fun field(json: String) = Value.One(Extractor(json = json))

    private fun read(value: Value, source: ExtractionSource): String? =
        ExtractorReader.read(value, source)

    private fun items(root: JsonElement, path: String): List<ExtractionSource> =
        JsonPath.read(root, path).map { ExtractionSource.ofJson(it) }

    private fun html(value: JsonElement, path: String): String? =
        read(field(path), ExtractionSource.ofJson(value))

    @Test
    fun `a wordpress answer gives every field the template reads`() {
        val answer = Json.parseToJsonElement(
            """
            [
              {
                "id": 1201,
                "date_gmt": "2026-12-25T06:30:00",
                "link": "https://example.lk/2026/12/25/first-story/",
                "title": {"rendered": "First story"},
                "excerpt": {"rendered": "<p>First summary.</p>"},
                "content": {"rendered": "<p>First body.</p>"},
                "_embedded": {
                  "wp:featuredmedia": [
                    {"source_url": "https://cdn.example.lk/featured-one.jpg"}
                  ]
                }
              },
              {
                "id": 1202,
                "date_gmt": "2026-12-25T05:10:00",
                "link": "https://example.lk/2026/12/25/second-story/",
                "title": {"rendered": "Second story"},
                "excerpt": {"rendered": "<p>Second summary.</p>"},
                "content": {"rendered": "<p>Second body.</p>"},
                "_embedded": {
                  "wp:featuredmedia": [
                    {"source_url": "https://cdn.example.lk/featured-two.jpg"}
                  ]
                }
              }
            ]
            """.trimIndent()
        )

        val posts = JsonPath.read(answer, "[*]")
        assertEquals(2, posts.size)
        assertEquals("1201", html(posts[0], "id"))
        assertEquals("First story", html(posts[0], "title.rendered"))
        assertEquals("<p>First summary.</p>", html(posts[0], "excerpt.rendered"))
        assertEquals("<p>First body.</p>", html(posts[0], "content.rendered"))
        assertEquals(
            "https://cdn.example.lk/featured-one.jpg",
            html(posts[0], "_embedded['wp:featuredmedia'][0].source_url")
        )
        assertEquals(
            "https://cdn.example.lk/featured-two.jpg",
            html(posts[1], "_embedded['wp:featuredmedia'][0].source_url")
        )
    }

    @Test
    fun `a newsfirst answer gives entries and their fields`() {
        val answer = Json.parseToJsonElement(
            """
            {
              "postResponseDto": [
                {
                  "id": 991,
                  "title": {"rendered": "First bulletin"},
                  "excerpt": {"rendered": "<p>Summary one.</p>"},
                  "date_gmt": "2026-12-25T04:10:00Z",
                  "post_url": "https://example.lk/news/991/first/",
                  "images": {"post_thumb": "https://cdn.example.lk/991.jpg"},
                  "content": {"rendered": "<p>Text one.</p>"}
                },
                {
                  "id": 992,
                  "title": {"rendered": "Second bulletin"},
                  "excerpt": {"rendered": "<p>Summary two.</p>"},
                  "date_gmt": "2026-12-25T03:40:00Z",
                  "post_url": "https://example.lk/news/992/second/",
                  "images": {"post_thumb": "https://cdn.example.lk/992.jpg"},
                  "content": {"rendered": "<p>Text two.</p>"}
                }
              ]
            }
            """.trimIndent()
        )

        val posts = JsonPath.read(answer, "postResponseDto[*]")
        assertEquals(2, posts.size)
        assertEquals("991", html(posts[0], "id"))
        assertEquals("First bulletin", html(posts[0], "title.rendered"))
        assertEquals("<p>Summary one.</p>", html(posts[0], "excerpt.rendered"))
        assertEquals("2026-12-25T04:10:00Z", html(posts[0], "date_gmt"))
        assertEquals("https://example.lk/news/991/first/", html(posts[0], "post_url"))
        assertEquals("https://cdn.example.lk/991.jpg", html(posts[0], "images.post_thumb"))
        assertEquals("<p>Text one.</p>", html(posts[0], "content.rendered"))
        assertEquals("Second bulletin", html(posts[1], "title.rendered"))
    }

    @Test
    fun `a next data page gives entries and replaces an image width`() {
        val page = ExtractionSource.ofPage(
            """
            <html><head><title>Topic</title></head><body>
            <script id="__NEXT_DATA__" type="application/json">
            {"props":{"pageProps":{"pageData":{"curations":[
              {"summaries":[
                {"link":"/sinhala/articles/c101","title":"First bulletin",
                 "description":"Summary one.","firstPublished":"2026-12-25T05:00:00Z",
                 "imageUrl":"https://cdn.example.lk/{width}.jpg"},
                {"link":"/sinhala/articles/c102","title":"Second bulletin",
                 "description":"Summary two.","firstPublished":"2026-12-25T04:30:00Z",
                 "imageUrl":"https://cdn.example.lk/{width}.jpg"}
              ]}
            ]}}}}
            </script>
            </body></html>
            """.trimIndent(),
            "https://example.lk/sinhala/topics/example"
        )
        val embedded = Embedded(
            find = Value.One(Extractor(css = "script#__NEXT_DATA__", text = ExtractorText.HTML))
        )

        val data = EmbeddedJson.read(embedded, page) ?: error("the page JSON is missing")
        val summaries = JsonPath.read(data, "props.pageProps.pageData.curations[*].summaries[*]")
        assertEquals(2, summaries.size)
        val first = ExtractionSource.ofJson(summaries[0])
        assertEquals("/sinhala/articles/c101", read(field("link"), first))
        assertEquals("First bulletin", read(field("title"), first))
        assertEquals("2026-12-25T05:00:00Z", read(field("firstPublished"), first))
        assertEquals(
            "https://cdn.example.lk/640.jpg",
            read(
                Value.One(
                    Extractor(
                        json = "imageUrl",
                        replace = listOf(Replacement(RecipePattern("\\{width\\}"), "640"))
                    )
                ),
                first
            )
        )
        assertEquals("Second bulletin", html(summaries[1], "title"))
    }

    @Test
    fun `a streamed next page gives one answer from several pushes`() {
        val page = ExtractionSource.ofPage(
            """
            <html><body>
            <script>self.__next_f.push([1,"{\"page\":\"/news\",\"items\":[{\"id\":1,\"headline\":\"First"])</script>
            <script>self.__next_f.push([1," story\"},{\"id\":2,\"headline\":\"Second story\"}]}"])</script>
            </body></html>
            """.trimIndent(),
            "https://example.lk/news"
        )
        val find = Value.One(
            Extractor(match = RecipePattern("self\\.__next_f\\.push\\(\\[1,\"(.*?)\"\\]\\)"))
        )

        assertEquals(2, ExtractorReader.readAll(find, page).size)
        val embedded = Embedded(find = find, join = true, decode = EmbeddedDecode.JS_STRING)
        val data = EmbeddedJson.read(embedded, page) ?: error("the joined JSON is missing")
        val stories = items(data, "items[*]")
        assertEquals(2, stories.size)
        assertEquals("First story", read(field("headline"), stories[0]))
        assertEquals("Second story", read(field("headline"), stories[1]))
    }

    @Test
    fun `embedded match picks the part that holds the json`() {
        val page = ExtractionSource.ofPage(
            """<script>window.DATA = {"items":[{"headline":"Picked"}]};</script>"""
        )
        val embedded = Embedded(
            find = Value.One(Extractor(css = "script", text = ExtractorText.HTML)),
            match = RecipePattern("window\\.DATA = (.*);")
        )

        val data = EmbeddedJson.read(embedded, page) ?: error("the page JSON is missing")
        assertEquals("Picked", html(data, "items[0].headline"))
    }

    @Test
    fun `broken embedded input gives nothing`() {
        val page = ExtractionSource.ofPage("""<script id="data">not json</script>""")

        assertNull(
            EmbeddedJson.read(
                Embedded(
                    find = Value.One(Extractor(css = "script#data", text = ExtractorText.HTML))
                ),
                page
            )
        )
        assertNull(
            EmbeddedJson.read(
                Embedded(find = Value.One(Extractor(css = "script#missing"))),
                page
            )
        )
        assertNull(
            EmbeddedJson.read(
                Embedded(
                    find = Value.One(Extractor(css = "script#data", text = ExtractorText.HTML)),
                    decode = EmbeddedDecode.JS_STRING
                ),
                page
            )
        )
        assertNull(
            EmbeddedJson.read(
                Embedded(
                    find = Value.One(Extractor(css = "script#data", text = ExtractorText.HTML)),
                    match = RecipePattern("(")
                ),
                page
            )
        )
    }
}
