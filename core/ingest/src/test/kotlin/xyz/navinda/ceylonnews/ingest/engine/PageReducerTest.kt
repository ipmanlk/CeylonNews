package xyz.navinda.ceylonnews.ingest.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.recipe.Extractor
import xyz.navinda.ceylonnews.ingest.recipe.Value

class PageReducerTest {
    @Test
    fun `reduction keeps json ld and recipe embedded scripts and drops the rest`() {
        val html = """
            <html>
              <head>
                <style>body { color: red; }</style>
                <link rel="stylesheet" href="/site.css">
                <script>window.tracker = 1;</script>
                <script type="application/ld+json">{"@type":"NewsArticle","headline":"Kept"}</script>
                <script id="embedded-data" type="application/json">{"story":{"body":"Kept too"}}</script>
              </head>
              <body>
                <!-- remove this comment -->
                <svg><circle cx="4" cy="4" r="4"></circle></svg>
                <div style="background:url(tracker.gif)">
                  <p>Visible story text.</p>
                </div>
                <img src="data:image/gif;base64,R0lGODlhAQABAAAA" alt="inline">
                <img data-src="/media/lazy.jpg" alt="lazy">
                <picture><source srcset="data:image/png;base64,AAAA"></picture>
              </body>
            </html>
        """.trimIndent()
        val finds = listOf(Value.One(Extractor(css = "script#embedded-data")))

        val reduced = PageReducer.reduce(html, finds)

        assertNotNull(reduced)
        val saved = reduced.orEmpty()
        assertTrue(saved.contains("application/ld+json"))
        assertTrue(saved.contains("Kept too"))
        assertFalse(saved.contains("window.tracker"))
        assertFalse(saved.contains("color: red"))
        assertFalse(saved.contains("site.css"))
        assertFalse(saved.contains("remove this comment"))
        assertFalse(saved.contains("<svg"))
        assertFalse(saved.contains("tracker.gif"))
        assertFalse(saved.contains("data:image"))
        assertFalse(saved.contains("inline"))
        assertTrue(saved.contains("data-src=\"/media/lazy.jpg\""))
        assertTrue(saved.contains("Visible story text."))
        assertEquals(saved, PageReducer.reduce(saved, finds))
    }

    @Test
    fun `a page over the cap is shrunk by removing presentation attributes`() {
        val label = "x".repeat(360)
        val links = buildString {
            repeat(1_200) {
                append("<a href=\"/story/$it\" role=\"button\" tabindex=\"0\" ")
                append("aria-label=\"$label\" loading=\"lazy\">Link $it</a>\n")
            }
        }
        val html = "<html><body><p>Story list.</p>$links</body></html>"
        assertTrue(html.toByteArray(Charsets.UTF_8).size > PageReducer.MAX_BYTES)

        val reduced = PageReducer.reduce(html)

        assertNotNull(reduced)
        assertTrue(reduced.orEmpty().toByteArray(Charsets.UTF_8).size <= PageReducer.MAX_BYTES)
        assertFalse(reduced.orEmpty().contains("aria-label"))
        assertTrue(reduced.orEmpty().contains("Link 1199"))
    }

    @Test
    fun `a page that stays over the cap after stripping is refused`() {
        val huge = "<html><body><p>${"A".repeat(PageReducer.MAX_BYTES + 4096)}</p></body></html>"
        assertNull(PageReducer.reduce(huge))
    }
}
