package xyz.navinda.ceylonnews.ingest.engine.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.engine.time.WordTable
import xyz.navinda.ceylonnews.ingest.recipe.Clean
import xyz.navinda.ceylonnews.ingest.recipe.RecipeDefaults
import xyz.navinda.ceylonnews.ingest.recipe.Tidy

class TidyRulesTest {
    private val baseUrl = "https://news.example/story"

    @Test
    fun `repeated title at the top is removed`() {
        val html = "<p>Storm warning</p><p>Useful reporting with enough detail for readers.</p>"
        val result = clean(html, Tidy(repeatedTitle = true), title = "Storm warning")
        assertEquals("Useful reporting with enough detail for readers.", result.text)
    }

    @Test
    fun `the only paragraph is kept even when it repeats the title`() {
        val html = "<p>Storm warning</p>"
        val result = clean(html, Tidy(repeatedTitle = true), title = "Storm warning")
        assertEquals("Storm warning", result.text)
    }

    @Test
    fun `a section label above a duplicate title leaves only the text`() {
        val html = """
            <h2><a href="https://news.example/video/">NewsFeed</a></h2>
            <h1><a href="https://news.example/story">Storm warning</a></h1>
            <p>Useful reporting with enough detail for readers.</p>
        """.trimIndent()
        val result = clean(
            html,
            Tidy(repeatedTitle = true, sectionLabel = true),
            title = "Storm warning"
        )
        assertEquals("Useful reporting with enough detail for readers.", result.text)
    }

    @Test
    fun `a title and publication line that share one block are removed`() {
        val html = """
            <p><strong>Local News</strong> Published December 12, 2026 4:15pm</p>
            <p>Useful reporting with enough detail for readers.</p>
        """.trimIndent()
        val result = clean(
            html,
            Tidy(repeatedTitle = true, dateLines = true),
            title = "Local News"
        )
        assertEquals("Useful reporting with enough detail for readers.", result.text)
    }

    @Test
    fun `leading and trailing date lines are removed`() {
        val html = """
            <p>3 hours ago</p>
            <p>Storm warning remains in force.</p>
            <p>Published On 7 Dec 2026</p>
        """.trimIndent()
        val result = clean(html, Tidy(dateLines = true))
        assertEquals("Storm warning remains in force.", result.text)
    }

    @Test
    fun `localized date lines use the language words`() {
        val sinhala = clean(
            "<p>Storm warning remains in force.</p><p>2026 දෙසැම්බර් 07</p>",
            Tidy(dateLines = true),
            words = TestWords.combined(TestWords.SINHALA)
        )
        assertEquals("Storm warning remains in force.", sinhala.text)
        val tamil = clean(
            "<p>Storm warning remains in force.</p><p>07 டிசம்பர் 2026</p>",
            Tidy(dateLines = true),
            words = TestWords.combined(TestWords.TAMIL)
        )
        assertEquals("Storm warning remains in force.", tamil.text)
    }

    @Test
    fun `a glued localized dateline is cut from the first paragraph`() {
        val html = """
            <p>2026 දෙසැම්බර් 12 | ප.ව. 07:21 මාතර සමූපකාර මූල්‍ය වංචාව සම්බන්ධයෙන්
              තවත් පුද්ගලයින් කිහිප දෙනෙකු අත්අඩංගුවට ගෙන ඇත.</p>
        """.trimIndent()
        val result = clean(
            html,
            Tidy(dateLines = true),
            words = TestWords.combined(TestWords.SINHALA)
        )
        assertTrue(result.text.contains("මාතර සමූපකාර"))
        assertFalse(result.text.contains("2026 දෙසැම්බර්"))
        assertFalse(result.text.contains("ප.ව."))
    }

    @Test
    fun `a sentence merely starting with updated or a bare year is kept`() {
        val prose = clean(
            "<p>Storm warning remains in force.</p><p>Updated 5 times since the report.</p>",
            Tidy(dateLines = true)
        )
        assertTrue(prose.text.contains("Updated 5 times since the report."))
        val relative = clean(
            "<p>Storm warning remains in force.</p><p>Updated 5 minutes ago</p>",
            Tidy(dateLines = true)
        )
        assertEquals("Storm warning remains in force.", relative.text)
        val year = clean(
            "<p>1945 - the war ended in Europe.</p>",
            Tidy(dateLines = true)
        )
        assertEquals("1945 - the war ended in Europe.", year.text)
    }

    @Test
    fun `trailing newsletter promo is removed and prose that mentions one stays`() {
        val html = """
            <p>Useful reporting with enough detail for readers.</p>
            <p>Subscribe to our newsletter for the day's headlines.</p>
        """.trimIndent()
        val result = clean(
            html,
            Tidy(trailingLinks = true),
            words = TestWords.ENGLISH,
            trailing = true
        )
        assertEquals("Useful reporting with enough detail for readers.", result.text)
        val prose = """
            <p>Useful reporting with enough detail for readers.</p>
            <p>The newsletter reported the results of the inquiry in detail.</p>
        """.trimIndent()
        val kept = clean(prose, Tidy(trailingLinks = true), trailing = true)
        assertTrue(kept.text.contains("reported the results"))
    }

    @Test
    fun `trailing copyright line and its footer wrapper are removed`() {
        val html = """
            <p>Useful reporting with enough detail for readers.</p>
            <section></section>
            <section>
              <h2>Contact Us</h2>
              <ul><li><a href="tel:+94110000000">+94 110 000 000</a></li></ul>
              <p>Example Newspapers (Private) Limited &copy; 2026 All Rights Reserved.</p>
            </section>
        """.trimIndent()
        val result = clean(html, Tidy(legalFooter = true), words = TestWords.ENGLISH)
        assertTrue(result.text.contains("Useful reporting"))
        assertFalse(result.text.contains("Contact Us"))
        assertFalse(result.text.contains("All Rights Reserved"))
    }

    @Test
    fun `a trailing paragraph that merely discusses copyright is kept`() {
        val html = """
            <p>Useful reporting with enough detail for readers.</p>
            <p>The court is still considering the copyright claim against the station.</p>
        """.trimIndent()
        val result = clean(html, Tidy(legalFooter = true), words = TestWords.ENGLISH)
        assertTrue(result.text.contains("copyright claim"))
    }

    @Test
    fun `a trailing related card is removed with its image`() {
        val html = """
            <p>Useful reporting with enough detail for readers.</p>
            <div>
              <a href="https://news.example/other"><img src="https://news.example/other.jpg"></a>
              <h4><a href="https://news.example/other">Another story headline</a></h4>
            </div>
        """.trimIndent()
        val result = clean(html, Tidy(trailingLinks = true), words = TestWords.ENGLISH)
        assertTrue(result.text.contains("Useful reporting"))
        assertFalse(result.text.contains("Another story headline"))
        assertFalse(result.html.contains("other.jpg"))
    }

    @Test
    fun `a labelled trailing tag block with one link is removed`() {
        val html = """
            <p>Useful reporting with enough detail for readers.</p>
            <p><a href="https://news.example/tag">Tags: Anton Plendon removed from the position!</a></p>
        """.trimIndent()
        val result = clean(html, Tidy(trailingLinks = true), words = TestWords.ENGLISH)
        assertTrue(result.text.contains("Useful reporting"))
        assertFalse(result.text.contains("Tags:"))
    }

    @Test
    fun `a trailing row of links is removed`() {
        val html = """
            <p>Useful reporting with enough detail for readers.</p>
            <ul>
              <li><a href="https://news.example/">Home</a></li>
              <li><a href="https://news.example/news">News</a></li>
            </ul>
        """.trimIndent()
        val result = clean(html, Tidy(trailingLinks = true), words = TestWords.ENGLISH)
        assertEquals("Useful reporting with enough detail for readers.", result.text)
    }

    @Test
    fun `a trailing paragraph with a real source link is kept`() {
        val html = """
            <p>Useful reporting with enough detail for readers.</p>
            <p>Read <a href="https://news.example/method">the methodology</a> for the
              full sample and weighting.</p>
        """.trimIndent()
        val result = clean(html, Tidy(trailingLinks = true), words = TestWords.ENGLISH)
        assertTrue(result.text.contains("the methodology"))
        assertTrue(result.text.contains("full sample and weighting"))
    }

    @Test
    fun `a trailing video embed is kept`() {
        val html = """
            <p>Useful reporting with enough detail for readers.</p>
            <div><iframe src="https://www.example.com/embed/abc" title="Video"></iframe></div>
        """.trimIndent()
        val result =
            clean(html, Tidy(trailingLinks = true, legalFooter = true), words = TestWords.ENGLISH)
        assertTrue(result.html.contains("<iframe"))
        assertTrue(result.html.contains("example.com/embed/abc"))
    }

    @Test
    fun `cleaning the same body twice gives the same result`() {
        val html = """
            <p><img src="https://news.example/lead.jpg"></p>
            <p>Useful article body with a complete sentence for readers.</p>
            <p>Published 3 hours ago</p>
        """.trimIndent()
        val once = clean(html, Tidy(dateLines = true), title = "Headline")
        val twice = BodyCleaner.clean(
            once.html,
            Clean(tidy = Tidy(dateLines = true)),
            TestWords.ENGLISH,
            "Headline",
            baseUrl
        )
        assertEquals(once.html, twice.html)
        assertEquals(once.text, twice.text)
    }

    @Test
    fun `a legal line inside the article wrapper does not take the article`() {
        val html = """
            <h1>Storm warning</h1>
            <div class="article">
              <p>First paragraph of useful reporting with enough detail for readers to follow.</p>
              <p>The second paragraph ends the story.</p>
              <p>Example Newspapers &copy; 2026 All Rights Reserved.</p>
            </div>
        """.trimIndent()
        val result = clean(html, Tidy(legalFooter = true), words = TestWords.ENGLISH)
        assertTrue(result.text.contains("Storm warning"))
        assertTrue(result.text.contains("First paragraph of useful reporting"))
        assertTrue(result.text.contains("The second paragraph ends the story."))
        assertFalse(result.text.contains("All Rights Reserved"))
    }

    @Test
    fun `a wrapper holding only the footer is removed`() {
        val html = """
            <p>Useful reporting with enough detail for readers.</p>
            <div class="footer">
              <p>Contact us on 011 000 0000.</p>
              <p>Example Newspapers &copy; 2026 All Rights Reserved.</p>
            </div>
        """.trimIndent()
        val result = clean(html, Tidy(legalFooter = true), words = TestWords.ENGLISH)
        assertEquals("Useful reporting with enough detail for readers.", result.text)
        assertFalse(result.html.contains("011 000 0000"))
    }

    @Test
    fun `a bare number is not a date line`() {
        val trailing = clean(
            "<p>Useful reporting with enough detail for readers.</p><p>25</p>",
            Tidy(dateLines = true)
        )
        assertEquals("Useful reporting with enough detail for readers. 25", trailing.text)
        val leading = clean(
            "<p>1,500</p><p>Useful reporting with enough detail for readers.</p>",
            Tidy(dateLines = true)
        )
        assertTrue(leading.text.contains("1,500"))
        val year = clean(
            "<p>2026</p><p>Useful reporting with enough detail for readers.</p>",
            Tidy(dateLines = true)
        )
        assertTrue(year.text.contains("2026"))
    }

    @Test
    fun `a full date, a clock and a number with a unit are still date lines`() {
        val date = clean(
            "<p>Useful reporting with enough detail for readers.</p><p>25/12/2026</p>",
            Tidy(dateLines = true)
        )
        assertEquals("Useful reporting with enough detail for readers.", date.text)
        val clock = clean(
            "<p>Useful reporting with enough detail for readers.</p><p>4:15pm</p>",
            Tidy(dateLines = true)
        )
        assertEquals("Useful reporting with enough detail for readers.", clock.text)
        val relative = clean(
            "<p>3 hours ago</p><p>Storm warning remains in force.</p>",
            Tidy(dateLines = true)
        )
        assertEquals("Storm warning remains in force.", relative.text)
        val sinhala = clean(
            "<p>Storm warning remains in force.</p><p>පැය 3 කට පෙර</p>",
            Tidy(dateLines = true),
            words = TestWords.combined(TestWords.SINHALA)
        )
        assertEquals("Storm warning remains in force.", sinhala.text)
    }

    private fun clean(
        html: String,
        tidy: Tidy,
        words: WordTable = TestWords.ENGLISH,
        title: String = "",
        trailing: Boolean = false
    ): CleanResult {
        val clean = Clean(
            remove = emptyList(),
            removeWords = emptyList(),
            leading = emptyList(),
            trailing = if (trailing) RecipeDefaults.CLEAN.trailing else emptyList(),
            anywhere = emptyList(),
            tidy = tidy
        )
        return BodyCleaner.clean(html, clean, words, title, baseUrl)
    }
}
