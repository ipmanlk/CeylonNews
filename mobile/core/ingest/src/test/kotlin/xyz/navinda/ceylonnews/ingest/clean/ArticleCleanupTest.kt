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
