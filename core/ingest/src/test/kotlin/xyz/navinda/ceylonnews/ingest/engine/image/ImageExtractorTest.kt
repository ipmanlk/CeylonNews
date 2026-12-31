package xyz.navinda.ceylonnews.ingest.engine.image

import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageExtractorTest {
    private val pageUrl = "https://news.example/articles/story"

    @Test
    fun `Open Graph image and dimensions are selected first`() {
        val page = """
            <meta property="og:image" content="/images/lead.jpg">
            <meta property="og:image:width" content="1200">
            <meta property="og:image:height" content="630">
            <meta name="twitter:image" content="/images/twitter.jpg">
        """.trimIndent()

        val image = ImageExtractor.extract(page, "", pageUrl)

        assertEquals("https://news.example/images/lead.jpg", image?.url)
        assertEquals(1200, image?.width)
        assertEquals(630, image?.height)
        assertEquals("open_graph", image?.source)
        assertEquals(pageUrl, image?.referer)
    }

    @Test
    fun `Twitter JSON-LD media and feed candidates are available as fallbacks`() {
        val twitter = ImageExtractor.extract(
            "<meta name='twitter:image' content='/twitter.jpg'>",
            "",
            pageUrl
        )
        val jsonLd = ImageExtractor.extract(
            "<script type='application/ld+json'>{\"image\":[\"/schema.jpg\"]}</script>",
            "",
            pageUrl
        )
        val media = ImageExtractor.extract(
            "<media:content url='/media.jpg' width='800' height='450'/>",
            "",
            pageUrl
        )
        val feed = ImageExtractor.extract("", "", pageUrl, "/feed.jpg")

        assertEquals("twitter", twitter?.source)
        assertEquals("json_ld", jsonLd?.source)
        assertEquals("media", media?.source)
        assertEquals("feed", feed?.source)
    }

    @Test
    fun `body image supports lazy sources and chooses wide source set candidate`() {
        val html = """
            <picture><source srcset="/small.jpg 320w, /large.jpg 900w">
              <img data-src="/lazy.jpg" width="900" height="600">
            </picture>
        """.trimIndent()

        val image = ImageExtractor.extract("", html, pageUrl)

        assertEquals("https://news.example/large.jpg", image?.url)
        assertEquals(900, image?.width)
        assertEquals("body", image?.source)
    }

    @Test
    fun `publisher grey placeholders are rejected`() {
        assertTrue(
            ImageExtractor.isRejectedImage(
                "https://static.files.bbci.co.uk/bbcdotcom/web/grey-placeholder.png"
            )
        )
        assertTrue(
            ImageExtractor.isRejectedImage("https://example.com/assets/1x1.gif")
        )
        assertFalse(
            ImageExtractor.isRejectedImage("https://example.com/assets/news-photo.jpg")
        )
    }

    @Test
    fun `data URI placeholder falls back to the lazy attribute`() {
        val html = "<img src='data:image/svg+xml;base64,AA' data-src='/img/story.jpg'>"

        val image = ImageExtractor.extract("", html, pageUrl)

        assertEquals("https://news.example/img/story.jpg", image?.url)
    }

    @Test
    fun `plain http images are upgraded when the page is secure`() {
        val image = ImageExtractor.extract(
            "<meta property='og:image' content='http://news.example/img/lead.jpg'>",
            "",
            pageUrl
        )

        assertEquals("https://news.example/img/lead.jpg", image?.url)
    }

    @Test
    fun `invalid tiny logo SVG data and blocked host images are rejected`() {
        val tiny = ImageExtractor.extract(
            "<meta property='og:image' content='/tiny.jpg'><meta property='og:image:width' content='1'>",
            "",
            pageUrl
        )
        val logo = ImageExtractor.extract("", "<img src='/brand.png' class='site-logo'>", pageUrl)
        val svg = ImageExtractor.extract(
            "<meta property='og:image' content='/mark.svg'>",
            "",
            pageUrl
        )
        val blocked = ImageExtractor.extract(
            "<meta property='og:image' content='https://ads.example/pixel.jpg'>",
            "",
            pageUrl,
            blockedHosts = setOf("ads.example")
        )
        val data = ImageExtractor.extract("", "<img src='data:image/png;base64,AA=='>", pageUrl)

        assertNull(tiny)
        assertNull(logo)
        assertNull(svg)
        assertNull(blocked)
        assertNull(data)
    }

    @Test
    fun `next image wrappers are unwrapped and listing width is bounded`() {
        val element = Jsoup.parseBodyFragment(
            "<img srcset=\"/_next/image?url=https%3A%2F%2Fmedia.example%2Flead.jpg" +
                "&amp;w=360&amp;q=60 360w, " +
                "/_next/image?url=https%3A%2F%2Fmedia.example%2Flead.jpg" +
                "&amp;w=1280&amp;q=60 1280w\">"
        ).selectFirst("img")!!

        val raw = ImageExtractor.bestSourceUrl(element, ImageExtractor.THUMBNAIL_WIDTH)
        assertEquals(
            "https://media.example/lead.jpg",
            ImageExtractor.resolveImageUrl(raw.orEmpty(), "https://publisher.example/")
        )
        assertEquals(
            "https://media.example/lead.jpg",
            ImageExtractor.resolveImageUrl(
                "/_next/image?url=https%3A%2F%2Fmedia.example%2Flead.jpg&w=1280&q=60",
                "https://publisher.example/"
            )
        )
    }

    @Test
    fun `image paths with spaces are encoded`() {
        assertEquals(
            "https://cdn.example/images/lead%201_large.webp",
            ImageExtractor.resolveImageUrl(
                "https://cdn.example/images/lead 1_large.webp",
                "https://publisher.example/"
            )
        )
    }

    @Test
    fun `encoded path separators are preserved for object storage URLs`() {
        assertEquals(
            "https://firebasestorage.googleapis.com/v0/b/news.appspot.com/o/articles%2Fstory-id" +
                "?alt=media&token=download-token",
            ImageExtractor.resolveImageUrl(
                "https://firebasestorage.googleapis.com/v0/b/news.appspot.com/" +
                    "o/articles%2Fstory-id?alt=media&token=download-token",
                "https://publisher.example/"
            )
        )
    }

    @Test
    fun `hero image is removed from article body without removing other media`() {
        val body = """
            <figure><img src="https://cdn.example/lead.jpg?size=large"><figcaption>Lead</figcaption></figure>
            <img src="https://cdn.example/other.jpg">
        """.trimIndent()

        val cleaned = ImageExtractor.removeRepeatedHero(
            body,
            "https://cdn.example/lead.jpg?size=card",
            pageUrl
        )

        assertFalse(cleaned.contains("lead.jpg"))
        assertTrue(cleaned.contains("other.jpg"))
    }
}
