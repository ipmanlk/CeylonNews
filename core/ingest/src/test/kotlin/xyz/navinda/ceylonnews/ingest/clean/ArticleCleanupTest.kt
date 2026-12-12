package xyz.navinda.ceylonnews.ingest.clean

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ArticleCleanupTest {
    @Test
    fun `title cleanup removes counters and publisher suffixes`() {
        assertEquals(
            "Govt denies claims",
            ArticleCleanup.cleanTitle("Govt denies claims - {{hitsCtrl.values.hits}} views")
        )
        assertEquals(
            "Govt denies claims",
            ArticleCleanup.cleanTitle("Govt denies claims | Daily Mirror")
        )
        assertEquals(
            "The Views of the Valley",
            ArticleCleanup.cleanTitle("The Views of the Valley")
        )
        assertEquals("Top 10 Views", ArticleCleanup.cleanTitle("Top 10 Views"))
        assertEquals(
            "Govt denies claims",
            ArticleCleanup.cleanTitle("Govt denies claims - 1,234 views")
        )
        assertEquals(
            "Govt denies claims",
            ArticleCleanup.cleanTitle("Govt denies claims (123 views)")
        )
        assertEquals(
            "Govt denies claims",
            ArticleCleanup.cleanTitle("Govt denies claims | 45 hits")
        )
    }

    @Test
    fun `title cleanup strips media labels and chained publisher brands`() {
        assertEquals(
            "Headline",
            ArticleCleanup.cleanTitle(
                "Headline PHOTOS & VIDEO I Sri Lanka Latest News - Sri Lanka News Update"
            )
        )
        assertEquals(
            "Headline",
            ArticleCleanup.cleanTitle("Headline | Sri Lanka Latest News")
        )
        assertEquals(
            "Headline",
            ArticleCleanup.cleanTitle("Headline Sri Lanka Latest News")
        )
        assertEquals(
            "Headline",
            ArticleCleanup.cleanTitle("Headline - Sri Lanka News Update")
        )
        assertEquals(
            "Headline",
            ArticleCleanup.cleanTitle("Headline PHOTOS & VIDEO")
        )
        assertEquals(
            "Evening News",
            ArticleCleanup.cleanTitle("Evening News")
        )
    }

    @Test
    fun `clean text removes glued date counters and boilerplate lines`() {
        val dirty = "- 20 09 2026 - 12:34 - {{hitsCtrl.values.hits}} views - .. " +
            "මහවැලි ගංගාවේ ඉහළ ධාරා"
        val cleaned = ArticleCleanup.cleanText(dirty)
        assertEquals(
            "මහවැලි ගංගාවේ ඉහළ ධාරා",
            cleaned
        )
        val byline = "(අංජුල මහික වීරරත්න)\n" +
            "අග්රාමාත්ය කාර්යාලයීය සංගමය ලේ දන් දෙයි."
        assertEquals(
            "අග්රාමාත්ය කාර්යාලයීය සංගමය ලේ දන් දෙයි.",
            ArticleCleanup.cleanText(byline)
        )
        val parenthetical = "(20) දින සිට වැසි ඇද හැලේ"
        assertEquals(parenthetical, ArticleCleanup.cleanText(parenthetical))
        assertEquals(
            "ටී.කේ.ජී. කපිල හිටපු ජනපති",
            ArticleCleanup.cleanText(
                "- 16 09 2026 - 07:44 - {{hitsCtrl.values.hits}} views - " +
                    "ටී.කේ.ජී. කපිල හිටපු ජනපති"
            )
        )
        assertEquals(
            "මහවැලි ගංගාවේ",
            ArticleCleanup.cleanText("- 20 09 2026 - 12:34 -  views - .. මහවැලි ගංගාවේ")
        )
        assertEquals(
            "මහවැලි ගංගාවේ",
            ArticleCleanup.cleanText("- 20 09 2026 - 12:34 මහවැලි ගංගාවේ")
        )
        assertEquals(
            "1945 - the war ended in Europe.",
            ArticleCleanup.cleanText("1945 - the war ended in Europe.")
        )
        assertEquals(
            "12:34 - the room was already full.",
            ArticleCleanup.cleanText("12:34 - the room was already full.")
        )
        assertEquals(
            "12:34 - views of the city were mixed.",
            ArticleCleanup.cleanText("12:34 - views of the city were mixed.")
        )
    }

    @Test
    fun `clean text drops standalone counters and credit lines`() {
        assertEquals(
            "මහවැලිය පිටාර ගලයි",
            ArticleCleanup.cleanText("- {{hitsCtrl.values.hits}} views\nමහවැලිය පිටාර ගලයි")
        )
        assertEquals(
            "මහවැලිය පිටාර ගලයි",
            ArticleCleanup.cleanText("12 views\nමහවැලිය පිටාර ගලයි")
        )
        assertEquals(
            "අග්රාමාත්ය කාර්යාලයීය සුබසාධක සංගමය ලේ දන් දෙයි.",
            ArticleCleanup.cleanText(
                "(අංජුල මහික වීරරත්න)\n" +
                    "අග්රාමාත්ය කාර්යාලයීය සුබසාධක සංගමය ලේ දන් දෙයි."
            )
        )
        assertEquals(
            "මෙහි සිදුවීම විස්තර කරන කතාව මෙන්න.",
            ArticleCleanup.cleanText(
                "(ඡායාරූප – ලංකාදීප)\nමෙහි සිදුවීම විස්තර කරන කතාව මෙන්න."
            )
        )
    }

    @Test
    fun `html cleanup removes widgets duplicate title and unsafe markup`() {
        val html = """
            <div id="content-body"><h2>Storm warning</h2>
              <p><span class="sr-time">- 20 09 2026 - 12:34</span>
              <span class="sr-views">- {{hitsCtrl.values.hits}} views</span>
              Storm warning. Useful reporting with enough detail.</p>
              <p class="share-widget">Share this article</p>
              <p><a href="/story?utm_source=feed&amp;page=2#comments" onclick="steal()">Read it</a>
              <script>alert('xss')</script><img src="data:image/png;base64,AAAA" onerror="steal()"></p>
            </div>
        """.trimIndent()

        val cleaned = ArticleCleanup.cleanHtml(html, "Storm warning", "https://news.example/story")

        assertFalse(cleaned.contains("hitsCtrl"))
        assertFalse(cleaned.contains("share-widget"))
        assertFalse(cleaned.contains("<h2>Storm warning</h2>"))
        assertFalse(cleaned.contains("script"))
        assertFalse(cleaned.contains("onclick"))
        assertFalse(cleaned.contains("data:image"))
        assertTrue(cleaned.contains("href=\"https://news.example/story?page=2\""))
        assertTrue(cleaned.contains("Useful reporting"))
    }

    @Test
    fun `clean html drops a duplicate title section kicker and trailing date`() {
        val html = """
            <div id="content-body">
              <div>
                <div data-testid="thumbnail"><img src="https://news.example/lead.jpg">
                  <p>Storm warning</p>
                </div>
                <div>
                  <header>
                    <h2><a href="https://news.example/video/">NewsFeed</a></h2>
                    <h1>Storm warning</h1>
                  </header>
                  <p>Useful reporting with enough detail for readers.</p>
                  <div>
                    <p><span>Published On 7 Dec 2026</span><span>7 Dec 2026</span></p>
                  </div>
                </div>
              </div>
            </div>
        """.trimIndent()

        val cleaned = ArticleCleanup.cleanHtml(
            html,
            "Storm warning",
            "https://news.example/story"
        )

        assertFalse(cleaned.contains("NewsFeed"))
        assertFalse(cleaned.contains("Published On"))
        assertFalse(cleaned.contains("7 Dec 2026"))
        assertFalse(cleaned.contains("<h1>Storm warning</h1>"))
        assertTrue(cleaned.contains("Useful reporting"))
        assertTrue(cleaned.contains("lead.jpg"))
    }

    @Test
    fun `clean html keeps the only paragraph even when it repeats the title`() {
        val html = "<div id=\"content-body\"><p>Storm warning</p></div>"

        val cleaned = ArticleCleanup.cleanHtml(html, "Storm warning", "https://news.example/story")

        assertTrue(cleaned.contains("Storm warning"))
    }

    @Test
    fun `clean html drops trailing newsletter promos and link lists`() {
        val html = """
            <div id="content-body">
              <p>Useful reporting with enough detail for readers.</p>
              <p>Get our flagship newsletter with all the headlines you need to start
                the day. <a href="https://news.example/newsletters">Sign up here.</a></p>
              <ul>
                <li><a href="https://news.example/">Home</a></li>
                <li><a href="https://news.example/news">News</a></li>
              </ul>
            </div>
        """.trimIndent()

        val cleaned = ArticleCleanup.cleanHtml(html, "Headline", "https://news.example/story")

        assertTrue(cleaned.contains("Useful reporting"))
        assertFalse(cleaned.contains("newsletter"))
        assertFalse(cleaned.contains("Sign up here"))
        assertFalse(cleaned.contains("Home"))
    }

    @Test
    fun `clean html drops a trailing publisher footer that lost its tag`() {
        val html = """
            <div id="content-body">
              <section>
                <p>Useful reporting with enough detail for readers.</p>
              </section>
              <section></section>
              <section>
                <h2>Contact Us</h2>
                <ul><li><a href="tel:+94110000000">+94 110 000 000</a></li></ul>
                <p>Upali Newspapers (Private) Limited &copy; 2026 All Rights Reserved.</p>
              </section>
            </div>
        """.trimIndent()

        val cleaned = ArticleCleanup.cleanHtml(html, "Headline", "https://news.example/story")

        assertTrue(cleaned.contains("Useful reporting"))
        assertFalse(cleaned.contains("Contact Us"))
        assertFalse(cleaned.contains("All Rights Reserved"))
        assertFalse(cleaned.contains("+94 110"))
    }

    @Test
    fun `clean html keeps a trailing video embed`() {
        val html = """
            <div id="content-body">
              <p>Useful reporting with enough detail for readers.</p>
              <div><iframe src="https://www.youtube.com/embed/abc" title="Video"></iframe></div>
            </div>
        """.trimIndent()

        val cleaned = ArticleCleanup.cleanHtml(html, "Headline", "https://news.example/story")

        assertTrue(cleaned.contains("<iframe"))
        assertTrue(cleaned.contains("youtube.com/embed/abc"))
    }

    @Test
    fun `clean html keeps a trailing paragraph that mentions a newsletter`() {
        val html = """
            <div id="content-body">
              <p>Useful reporting with enough detail for readers.</p>
              <p>The newsletter reported the results of the inquiry in detail.</p>
            </div>
        """.trimIndent()

        val cleaned = ArticleCleanup.cleanHtml(html, "Headline", "https://news.example/story")

        assertTrue(cleaned.contains("reported the results"))
    }

    @Test
    fun `clean html keeps a trailing paragraph that discusses copyright`() {
        val html = """
            <div id="content-body">
              <p>Useful reporting with enough detail for readers.</p>
              <p>The court is still considering the copyright claim against the station.</p>
            </div>
        """.trimIndent()

        val cleaned = ArticleCleanup.cleanHtml(html, "Headline", "https://news.example/story")

        assertTrue(cleaned.contains("copyright claim"))
    }

    @Test
    fun `clean html drops a trailing related card`() {
        val html = """
            <div id="content-body">
              <p>Useful reporting with enough detail for readers.</p>
              <div>
                <a href="https://news.example/other"><img src="https://news.example/other.jpg"></a>
                <h4><a href="https://news.example/other">Another story headline</a></h4>
              </div>
            </div>
        """.trimIndent()

        val cleaned = ArticleCleanup.cleanHtml(html, "Headline", "https://news.example/story")

        assertTrue(cleaned.contains("Useful reporting"))
        assertFalse(cleaned.contains("Another story headline"))
        assertFalse(cleaned.contains("other.jpg"))
    }

    @Test
    fun `clean html keeps a trailing paragraph with a real source link`() {
        val html = """
            <div id="content-body">
              <p>Useful reporting with enough detail for readers.</p>
              <p>Read <a href="https://news.example/method">the methodology</a> for the
                full sample and weighting.</p>
            </div>
        """.trimIndent()

        val cleaned = ArticleCleanup.cleanHtml(html, "Headline", "https://news.example/story")

        assertTrue(cleaned.contains("the methodology"))
        assertTrue(cleaned.contains("full sample and weighting"))
    }

    @Test
    fun `clean text drops a trailing published line`() {
        val text = "Storm warning remains in force.\nPublished On 7 Dec 2026"

        assertEquals(
            "Storm warning remains in force.",
            ArticleCleanup.cleanText(text)
        )
    }

    @Test
    fun `clean text drops a trailing localized date line`() {
        assertEquals(
            "Storm warning remains in force.",
            ArticleCleanup.cleanText(
                "Storm warning remains in force.\n2026 දෙසැම්බර් 07"
            )
        )
        assertEquals(
            "Storm warning remains in force.",
            ArticleCleanup.cleanText(
                "Storm warning remains in force.\n07 டிசம்பர் 2026"
            )
        )
    }

    @Test
    fun `clean text keeps a trailing sentence that merely starts with updated`() {
        val text = "Storm warning remains in force.\nUpdated 5 times since the report."

        assertEquals(
            "Storm warning remains in force. Updated 5 times since the report.",
            ArticleCleanup.cleanText(text)
        )
        assertEquals(
            "Storm warning remains in force.",
            ArticleCleanup.cleanText("Storm warning remains in force.\nUpdated 5 minutes ago")
        )
    }

    @Test
    fun `clean text drops an injected publisher brand between sentences`() {
        assertEquals(
            "The warning remains in force. The next sentence follows.",
            ArticleCleanup.cleanText(
                "The warning remains in force.Sri Lanka Latest News The next sentence follows."
            )
        )
        assertEquals(
            "Sri Lanka news outlets reported the warning.",
            ArticleCleanup.cleanText("Sri Lanka news outlets reported the warning.")
        )
    }

    @Test
    fun `clean html removes a title and publication line that share one block`() {
        val html = """
            <div id="content-body">
              <p><strong>Local News</strong> Published December 12, 2026 4:15pm</p>
              <p>Useful reporting with enough detail for readers.</p>
            </div>
        """.trimIndent()

        val cleaned = ArticleCleanup.cleanHtml(html, "Local News", "https://news.example/story")

        assertTrue(cleaned.contains("Useful reporting"))
        assertFalse(cleaned.contains("Published"))
        assertFalse(cleaned.contains("Local News"))
    }

    @Test
    fun `clean html removes a localized dateline glued to the first paragraph`() {
        val html = """
            <div id="content-body">
              <p>2026 දෙසැම්බර් 12 | ප.ව. 07:21 මාතර සමූපකාර මූල්‍ය වංචාව සම්බන්ධයෙන්
                තවත් පුද්ගලයින් කිහිප දෙනෙකු අත්අඩංගුවට ගෙන ඇත.</p>
            </div>
        """.trimIndent()

        val cleaned = ArticleCleanup.cleanHtml(html, "Headline", "https://news.example/story")

        assertTrue(cleaned.contains("මාතර සමූපකාර"))
        assertFalse(cleaned.contains("2026 දෙසැම්බර්"))
        assertFalse(cleaned.contains("ප.ව."))
    }

    @Test
    fun `clean html removes a leading relative timestamp`() {
        val html = """
            <div id="content-body">
              <p>3 hours ago</p>
              <p>Useful reporting with enough detail for readers.</p>
            </div>
        """.trimIndent()

        val cleaned = ArticleCleanup.cleanHtml(html, "Headline", "https://news.example/story")

        assertTrue(cleaned.contains("Useful reporting"))
        assertFalse(cleaned.contains("3 hours ago"))
    }

    @Test
    fun `clean html removes a labelled trailing tag block with one link`() {
        val html = """
            <div id="content-body">
              <p>Useful reporting with enough detail for readers.</p>
              <p><a href="https://news.example/tag">Tags: Anton Plendon removed from the position!</a></p>
            </div>
        """.trimIndent()

        val cleaned = ArticleCleanup.cleanHtml(html, "Headline", "https://news.example/story")

        assertTrue(cleaned.contains("Useful reporting"))
        assertFalse(cleaned.contains("Tags:"))
    }

    @Test
    fun `clean html keeps useful byline independent prose and is idempotent`() {
        val html = """
            <p><img src="https://news.example/lead.jpg"></p>
            <p>(Reporter Name)</p>
            <p>Useful article body with a complete sentence for readers.</p>
        """.trimIndent()
        val once = ArticleCleanup.cleanHtml(html, "Headline", "https://news.example/story")
        val twice = ArticleCleanup.cleanHtml(once, "Headline", "https://news.example/story")
        assertFalse(once.contains("Reporter Name"))
        assertTrue(once.contains("Useful article body"))
        assertEquals(once, twice)
    }
}
