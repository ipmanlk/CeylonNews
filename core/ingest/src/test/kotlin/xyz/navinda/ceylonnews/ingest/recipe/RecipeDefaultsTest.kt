package xyz.navinda.ceylonnews.ingest.recipe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.engine.FailureKind

/** The format's defaults live in the types, so the app never invents one of its own. */
class RecipeDefaultsTest {
    @Test
    fun `site falls back to the island time zone and to no overrides`() {
        val site = Site(domains = listOf("example.lk"))
        assertEquals("Asia/Colombo", site.timezone)
        assertEquals(null, site.hosts)
        assertEquals(null, site.charset)
        assertEquals(null, site.headers)
        assertEquals(null, site.hostAliases)
        assertEquals(null, site.identity)
        assertEquals(null, site.robots)
    }

    @Test
    fun `dates start empty and read day first`() {
        val dates = Dates()
        assertTrue(dates.formats.isEmpty())
        assertTrue(dates.zones.isEmpty())
        assertEquals(DateOrder.DAY_MONTH_YEAR, dates.order)
    }

    @Test
    fun `browser waits for quiet traffic and takes the page as a document`() {
        val browser = Browser()
        assertEquals(null, browser.waitFor)
        assertEquals(1_500, browser.quietMs)
        assertEquals(20_000, browser.maxMs)
        assertEquals(false, browser.scroll)
        assertEquals(false, browser.images)
        assertTrue(browser.allowScripts.isEmpty())
        assertTrue(browser.allowXhr.isEmpty())
        assertTrue(browser.dismiss.isEmpty())
        assertEquals(BrowserCapture.DOM, browser.capture)
    }

    @Test
    fun `requests try plain HTTP with a GET`() {
        val fetch = Fetch(url = "https://example.lk/")
        assertEquals(listOf(Via.HTTP), fetch.via)
        assertEquals(HttpMethod.GET, fetch.method)
        assertEquals(null, fetch.query)
        assertEquals(null, fetch.headers)
        assertEquals(null, fetch.body)
        assertEquals(null, fetch.prepare)
        assertEquals(null, fetch.browser)
    }

    @Test
    fun `a listing of its own checks every sixty minutes and uses fifty stories`() {
        val listing = Listing.Own(
            fetch = Fetch(url = "https://example.lk/"),
            parse = Parse(
                kind = ParseAs.HTML,
                items = "article",
                url = Value.One(Extractor(css = "a"))
            )
        )
        assertEquals(50, listing.limit)
        assertEquals(emptyList<String>(), listing.covers)
        assertEquals(60, listing.everyMinutes)
        assertEquals(null, listing.lists)
        assertEquals(null, listing.links)
        assertEquals(null, listing.checks)
        assertEquals(null, listing.fill)
    }

    @Test
    fun `a listing that reuses history asks for it every sixty minutes`() {
        val listing = Listing.SameAsHistory()
        assertEquals(ListingAlias.HISTORY, listing.sameAs)
        assertEquals(60, listing.everyMinutes)
    }

    @Test
    fun `history expects exact times, joins home and rechecks three days`() {
        val history = historyPages(Pager.Page())
        assertEquals(ListingTime.EXACT, history.time)
        assertEquals(0, history.orderSlackMinutes)
        assertEquals(true, history.joinsHome)
        assertEquals(365, history.maxAgeDays)
        assertEquals(3, history.recheckDays)
        assertEquals(null, history.links)
        assertEquals(null, history.checks)
        assertEquals(null, history.fill)
    }

    @Test
    fun `every pager starts from the format's first value`() {
        val time = Pager.Time()
        assertEquals(PagerTimeFormat.ISO_UTC, time.format)
        assertEquals(1_000, time.overlapMs)
        assertEquals(null, time.ties)

        assertEquals(PagerBy.NONE, Pager.None().by)
        assertEquals(1, Pager.Page().first)
        assertEquals(0, Pager.Offset(step = 30).first)
        assertEquals(null, Pager.Next(take = Value.One(Extractor(constant = "x"))).first)
        assertEquals(null, Pager.Date(step = DateStep.DAY).weekday)
        assertEquals(null, Pager.Segments().match)
    }

    @Test
    fun `fill opens at most six pages and reads a listing only when asked`() {
        val page = Fill.FromPage(fields = listOf(FillField.TITLE))
        assertEquals(FillFrom.PAGE, page.from)
        assertEquals(6, page.max)

        val listing = Fill.FromListing(
            fields = listOf(FillField.IMAGE),
            fetch = Fetch(url = "https://example.lk/"),
            parse = Parse(
                kind = ParseAs.HTML,
                items = "article",
                url = Value.One(Extractor(css = "a"))
            )
        )
        assertEquals(FillFrom.LISTING, listing.from)
    }

    @Test
    fun `an article reads the page for its text and falls back to the excerpt`() {
        val article = Article()
        assertEquals(2, article.from.size)
        assertEquals(ArticleAs.PAGE, article.from[0].kind)
        assertEquals("{url}", article.from[0].fetch?.url)
        assertEquals(ArticleAs.EXCERPT, article.from[1].kind)
        assertEquals(1, article.from[1].quality?.minChars)
        assertEquals(1, article.from[1].quality?.minCharsSelected)
        assertEquals(false, article.from[1].quality?.needsSentence)
        assertEquals(Value.Many(listOf(Extractor(readable = true))), article.body)
        assertEquals(null, article.checks)
    }

    @Test
    fun `an article title is og title, then JSON LD, then the heading`() {
        val extracts = RecipeDefaults.ARTICLE_TITLE
        assertEquals(
            listOf(Extractor(meta = "og:title"), Extractor(ld = "headline"), Extractor(css = "h1")),
            (extracts as Value.Many).items
        )
    }

    @Test
    fun `the lead image is og image, then twitter image, then the card, then the text`() {
        val image = ArticleImage()
        assertEquals(4, image.from.size)
        assertEquals(RecipeDefaults.IMAGE_REJECT, image.reject)
        assertEquals(64, image.minWidth)
        assertEquals(ImageReferer.ARTICLE, image.referer)
        assertEquals(listOf("data-src", "data-original", "data-lazy-src"), image.lazyAttributes)
    }

    @Test
    fun `quality holds the format's minimums`() {
        val quality = Quality()
        assertEquals(200, quality.minChars)
        assertEquals(60, quality.minCharsSelected)
        assertEquals(0.5, quality.maxLinkShare, 0.0)
        assertEquals(true, quality.needsSentence)
        assertEquals(50, quality.imageCredit)
        assertEquals(200, quality.embedCredit)
        assertEquals(MaxPhrases(list = "related", max = 1), quality.maxPhrases)
    }

    @Test
    fun `cleaning drops ad words and switches every tidy rule on`() {
        val clean = Clean()
        assertTrue(clean.remove.contains(".sharedaddy"))
        assertTrue(clean.removeWords.contains("advert"))
        assertEquals(46, clean.removeWords.size)
        assertTrue(clean.removeWords.contains("also-read"))
        assertTrue(clean.removeWords.contains("widget-area"))
        assertTrue(clean.removeWords.contains("sidebar-widget"))
        assertFalse(clean.removeWords.contains("widget"))
        assertTrue(clean.leading.isEmpty())
        assertEquals(3, clean.trailing.size)
        assertEquals(2, clean.anywhere.size)
        assertEquals(
            Tidy(
                repeatedTitle = true,
                sectionLabel = true,
                trailingLinks = true,
                dateLines = true,
                legalFooter = true
            ),
            clean.tidy
        )
    }

    @Test
    fun `card steps trim template placeholders, view counts and the post footer`() {
        val card = Card()
        assertEquals(2, card.title.size)
        assertEquals(2, card.excerpt.size)
        assertEquals(RecipeDefaults.CARD_TITLE, card.title)
        assertEquals(RecipeDefaults.CARD_EXCERPT, card.excerpt)
    }

    @Test
    fun `an extractor names one source and leaves the text mode to the reader`() {
        val extractor = Extractor(css = "p")
        assertEquals(null, extractor.json)
        assertEquals(null, extractor.xml)
        assertEquals(null, extractor.meta)
        assertEquals(null, extractor.ld)
        assertEquals(null, extractor.url)
        assertEquals(null, extractor.constant)
        assertEquals(null, extractor.readable)
        assertEquals(null, extractor.attr)
        assertEquals(null, extractor.text)
        assertEquals(null, extractor.all)
        assertEquals(null, extractor.match)
        assertEquals(null, extractor.replace)
        assertEquals(null, extractor.then)
        assertEquals(null, extractor.format)
        assertEquals(null, extractor.zone)
    }

    @Test
    fun `page JSON is joined only when asked and decoded only when it must be`() {
        val embedded = Embedded(find = Value.One(Extractor(constant = "{}")))
        assertEquals(null, embedded.join)
        assertEquals(null, embedded.decode)
        assertEquals(null, embedded.match)
    }

    @Test
    fun `a parser takes the page as the base and leaves list paths alone`() {
        val parse = Parse(kind = ParseAs.HTML)
        assertEquals(null, parse.items)
        assertEquals(null, parse.base)
        assertEquals(null, parse.titleFromUrl)
        assertEquals(null, parse.ref)
    }

    @Test
    fun `the engine level is one for every known field`() {
        assertEquals(1, EngineLevel.CURRENT)
        assertTrue(EngineLevel.fields().isNotEmpty())
        EngineLevel.fields().forEach { field ->
            assertEquals(field, 1, EngineLevel.since(field))
        }
    }

    @Test
    fun `only four failure kinds blame the recipe`() {
        val blamed = FailureKind.entries.filter { it.isRecipeProblem }.toSet()
        assertEquals(
            setOf(
                FailureKind.WRONG_TYPE,
                FailureKind.NO_ITEMS,
                FailureKind.NO_BODY,
                FailureKind.CHECKS_FAILED
            ),
            blamed
        )
    }

    private fun historyPages(pager: Pager): History.Pages = History.Pages(
        fetch = Fetch(url = "https://example.lk/"),
        parse = HistoryParse.Latest,
        lists = listOf(HistoryList(id = "main")),
        pager = pager
    )
}
