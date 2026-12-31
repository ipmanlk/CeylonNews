package xyz.navinda.ceylonnews.ingest.engine.list

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.engine.TimePrecision
import xyz.navinda.ceylonnews.ingest.engine.TimeSource
import xyz.navinda.ceylonnews.ingest.recipe.Extractor
import xyz.navinda.ceylonnews.ingest.recipe.Parse
import xyz.navinda.ceylonnews.ingest.recipe.ParseAs
import xyz.navinda.ceylonnews.ingest.recipe.RecipePattern
import xyz.navinda.ceylonnews.ingest.recipe.Value

class HtmlListParserTest {
    private val dates = ListTestDates.dates

    private fun parse(answer: String, rules: Parse = cardRules()): ParsedList =
        ListParser.parse(rules, answer, "https://example.test/news/", dates)

    @Test
    fun `html reads cards by selector and skips a card without an address`() {
        val items = parse(PAGE).items

        assertEquals(2, items.size)
        val one = items[0]
        assertEquals("/one", one.url)
        assertEquals("One title", one.title)
        assertEquals("Teaser one", one.excerpt)
        assertEquals("/img/one.jpg", one.image)
        assertTime(one.time, "2026-12-04T08:30:00Z")

        assertEquals("https://example.test/two", items[1].url)
        assertEquals("Two title", items[1].title)
        assertNull(items[1].excerpt)
        assertNull(items[1].image)
        assertTime(items[1].time, "2026-12-04T07:30:00Z")
    }

    @Test
    fun `a fragment works the same as a whole page`() {
        val items = parse(FRAGMENT, fragmentRules()).items

        assertEquals(listOf("/a", "/b"), items.map { it.url })
        assertEquals(listOf("A", "B"), items.map { it.title })
    }

    @Test
    fun `a damaged card does not take the nested card's fields`() {
        val rules = Parse(
            kind = ParseAs.HTML,
            items = "div.story",
            url = Value.One(Extractor(css = "a", attr = "href")),
            title = Value.One(Extractor(css = "h2"))
        )
        val items = parse(NESTED_CARDS, rules).items

        assertEquals(listOf("/outer", "/inner"), items.map { it.url })
        assertNull(items[0].title)
        assertEquals("Inner title", items[1].title)
    }

    @Test
    fun `damaged html keeps the readable cards`() {
        val items = parse(DAMAGED).items

        assertEquals(listOf("/broken", "/kept"), items.map { it.url })
        assertEquals("Kept card", items[1].title)
    }

    @Test
    fun `a time read from the story address sees the card's link`() {
        val rules = Parse(
            kind = ParseAs.HTML,
            items = "div.story",
            url = Value.One(Extractor(css = "h2 a", attr = "href")),
            title = Value.One(Extractor(css = "h2")),
            time = Value.One(Extractor(url = RecipePattern("-(\\d{10})$"), format = "epoch_s"))
        )
        val items = parse(ADDRESS_TIMES, rules).items

        assertEquals(2, items.size)
        assertNotNull(items[0].time)
        assertEquals("2026-12-26T05:15:16Z", items[0].time?.at?.toString())
        assertEquals(TimePrecision.EXACT, items[0].time?.precision)
        assertEquals(TimeSource.LIST, items[0].time?.source)
    }

    @Test
    fun `a card selector is required`() {
        val rules = cardRules().copy(items = null)

        assertTrue(parse(PAGE, rules).items.isEmpty())
    }

    @Test
    fun `a story address value is required`() {
        val rules = cardRules().copy(url = null)

        assertTrue(parse(PAGE, rules).items.isEmpty())
    }

    @Test
    fun `empty and unusable answers give no cards`() {
        assertTrue(parse("").items.isEmpty())
        assertTrue(parse("plain text, not a page").items.isEmpty())
        assertTrue(parse("<html><body><p>Nothing to list</p></body></html>").items.isEmpty())
    }

    private fun assertTime(time: xyz.navinda.ceylonnews.ingest.engine.ParsedTime?, at: String) {
        assertNotNull(time)
        assertEquals(at, time?.at?.toString())
        assertEquals(TimePrecision.HOUR, time?.precision)
        assertEquals(TimeSource.LIST, time?.source)
    }

    private fun cardRules(): Parse = Parse(
        kind = ParseAs.HTML,
        items = "div.story",
        url = Value.One(Extractor(css = "h2 a", attr = "href")),
        title = Value.One(Extractor(css = "h2")),
        excerpt = Value.One(Extractor(css = "p.teaser")),
        image = Value.One(Extractor(css = "img.thumb", attr = "src")),
        time = Value.One(Extractor(css = "span.age"))
    )

    private fun fragmentRules(): Parse = Parse(
        kind = ParseAs.HTML,
        items = "article.card",
        url = Value.One(Extractor(css = "a", attr = "href")),
        title = Value.One(Extractor(css = "a"))
    )

    private companion object {
        val PAGE = """
            <html><body>
              <div class="story">
                <h2><a href="/one">One title</a></h2>
                <p class="teaser">Teaser one</p>
                <img class="thumb" src="/img/one.jpg">
                <span class="age">3 hours ago</span>
              </div>
              <div class="story">
                <h2><a href="https://example.test/two">Two title</a></h2>
                <span class="age">4 hours ago</span>
              </div>
              <div class="story">
                <h2>No address card</h2>
              </div>
            </body></html>
        """.trimIndent()

        val FRAGMENT = """
            <article class="card"><a href="/a">A</a></article>
            <article class="card"><a href="/b">B</a></article>
        """.trimIndent()

        val ADDRESS_TIMES = """
            <html><body>
              <div class="story"><h2><a href="/article/one-1798262116">One</a></h2></div>
              <div class="story"><h2><a href="/article/two-1798250869">Two</a></h2></div>
            </body></html>
        """.trimIndent()

        val DAMAGED = """
            <html><body>
              <div class="story"><h2><a href="/broken">Broken card</a></h2>
                <p class="teaser">A paragraph that is never closed
              <div class="story"><h2><a href="/kept">Kept card</a></h2></div>
            </body></html>
        """.trimIndent()

        val NESTED_CARDS = """
            <html><body>
              <div class="story"><a href="/outer">Outer card</a>
                <div class="story"><a href="/inner">Inner card</a><h2>Inner title</h2></div>
              </div>
            </body></html>
        """.trimIndent()
    }
}
