package xyz.navinda.ceylonnews.ingest.engine.list

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.engine.TimePrecision
import xyz.navinda.ceylonnews.ingest.engine.TimeSource
import xyz.navinda.ceylonnews.ingest.recipe.Embedded
import xyz.navinda.ceylonnews.ingest.recipe.Extractor
import xyz.navinda.ceylonnews.ingest.recipe.ExtractorText
import xyz.navinda.ceylonnews.ingest.recipe.Parse
import xyz.navinda.ceylonnews.ingest.recipe.ParseAs
import xyz.navinda.ceylonnews.ingest.recipe.Value

class JsonListParserTest {
    private val dates = ListTestDates.dates

    private fun parse(answer: String, rules: Parse): ParsedList =
        ListParser.parse(rules, answer, "https://example.test/api/list", dates)

    @Test
    fun `json reads entries by path and ignores those without a link`() {
        val items = parse(LIST, listRules()).items

        assertEquals(2, items.size)
        val alpha = items[0]
        assertEquals("https://example.test/a", alpha.url)
        assertEquals("Alpha", alpha.title)
        assertEquals("Short summary", alpha.excerpt)
        assertEquals("/img/a.jpg", alpha.image)
        assertEquals("7", alpha.ref)
        assertNotNull(alpha.time)
        assertEquals("2026-12-04T04:30:00Z", alpha.time?.at?.toString())
        assertEquals(TimeSource.LIST, alpha.time?.source)

        val beta = items[1]
        assertEquals("/b", beta.url)
        assertNull(beta.time)
        assertNull(beta.ref)
    }

    @Test
    fun `an empty items path means every entry of the outer list`() {
        val items = parse(
            """[{"link":"/one","headline":"One"},{"link":"/two","headline":"Two"}]""",
            Parse(
                kind = ParseAs.JSON,
                url = Value.One(Extractor(json = "link")),
                title = Value.One(Extractor(json = "headline"))
            )
        ).items

        assertEquals(listOf("/one", "/two"), items.map { it.url })
        assertEquals(listOf("One", "Two"), items.map { it.title })
    }

    @Test
    fun `embedded json is found inside a page`() {
        val items = parse(EMBEDDED_PAGE, embeddedRules()).items

        assertEquals(1, items.size)
        assertEquals("/c", items[0].url)
        assertEquals("Gamma", items[0].title)
    }

    @Test
    fun `a date format declared on the extractor is used`() {
        val items = parse(
            """{"items":[{"link":"/dated","stamp":"261204"}]}""",
            Parse(
                kind = ParseAs.JSON,
                items = "items[*]",
                url = Value.One(Extractor(json = "link")),
                time = Value.One(Extractor(json = "stamp", format = "yyMMdd"))
            )
        ).items

        assertEquals(1, items.size)
        val time = items[0].time
        assertNotNull(time)
        assertEquals("2026-12-03T18:30:00Z", time?.at?.toString())
        assertEquals(TimePrecision.DAY, time?.precision)
    }

    @Test
    fun `a body stays as the raw html the list carries`() {
        val items = parse(
            """[{"link":"/body","body":"<p>Raw body</p>"}]""",
            Parse(
                kind = ParseAs.JSON,
                url = Value.One(Extractor(json = "link")),
                body = Value.One(Extractor(json = "body"))
            )
        ).items

        assertEquals("<p>Raw body</p>", items[0].body)
    }

    @Test
    fun `broken or unreadable answers give no cards`() {
        assertTrue(parse("", listRules()).items.isEmpty())
        assertTrue(parse("{not json", listRules()).items.isEmpty())
        assertTrue(parse("""{"data":{}}""", listRules()).items.isEmpty())
        assertTrue(
            parse(
                "[1,2,3]",
                Parse(kind = ParseAs.JSON, url = Value.One(Extractor(json = "link")))
            ).items.isEmpty()
        )
        assertTrue(
            parse(
                """<html><body><p>No embedded data</p></body></html>""",
                embeddedRules()
            ).items.isEmpty()
        )
    }

    @Test
    fun `a json list needs a link value before it gives cards`() {
        val rules = Parse(kind = ParseAs.JSON, title = Value.One(Extractor(json = "headline")))

        assertTrue(parse(LIST, rules).items.isEmpty())
    }

    private fun listRules(): Parse = Parse(
        kind = ParseAs.JSON,
        items = "data.items[*]",
        url = Value.One(Extractor(json = "link")),
        title = Value.One(Extractor(json = "headline")),
        excerpt = Value.One(Extractor(json = "summary")),
        image = Value.One(Extractor(json = "image")),
        ref = Value.One(Extractor(json = "id")),
        time = Value.One(Extractor(json = "published"))
    )

    private fun embeddedRules(): Parse = Parse(
        kind = ParseAs.JSON,
        embedded = Embedded(
            find = Value.One(
                Extractor(css = "script#__NEXT_DATA__", text = ExtractorText.HTML)
            )
        ),
        items = "props.pageProps.items[*]",
        url = Value.One(Extractor(json = "link")),
        title = Value.One(Extractor(json = "headline"))
    )

    private companion object {
        val LIST = """
            {"data":{"items":[
              {"link":"https://example.test/a","headline":"Alpha","summary":"Short summary",
               "image":"/img/a.jpg","published":"2026-12-04T10:00:00+05:30","id":7},
              {"headline":"No link","published":"2026-12-04T10:00:00+05:30"},
              {"link":"/b","headline":"Beta","published":"a date the parser cannot read"}
            ]}}
        """.trimIndent()

        val EMBEDDED_PAGE = """
            <html><head>
              <script id="__NEXT_DATA__" type="application/json">
                {"props":{"pageProps":{"items":[{"link":"/c","headline":"Gamma"}]}}}
              </script>
            </head><body><div>Page body</div></body></html>
        """.trimIndent()
    }
}
