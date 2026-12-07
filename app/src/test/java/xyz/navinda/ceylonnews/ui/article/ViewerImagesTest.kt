package xyz.navinda.ceylonnews.ui.article

import org.junit.Assert.assertEquals
import org.junit.Test
import xyz.navinda.ceylonnews.data.model.ContentBlock
import xyz.navinda.ceylonnews.data.model.Span

/**
 * The viewer-list contract: the hero leads, body images follow in order, and
 * an article without images yields no viewer.
 */
class ViewerImagesTest {
    @Test
    fun `the hero leads and body images follow in order`() {
        val images = viewerImages(
            heroUrl = "https://example.test/hero.jpg",
            heroAlt = "Story",
            blocks = listOf(
                ContentBlock.Paragraph(listOf(Span("Words"))),
                image("https://example.test/one.jpg", "First"),
                ContentBlock.ListBlock(
                    ordered = false,
                    items = listOf(listOf(image("https://example.test/two.jpg", "")))
                ),
                ContentBlock.Quote(
                    blocks = listOf(image("https://example.test/three.jpg", "Third"))
                )
            )
        )

        assertEquals(
            listOf(
                ViewerImage("https://example.test/hero.jpg", "Story"),
                ViewerImage("https://example.test/one.jpg", "First"),
                ViewerImage("https://example.test/two.jpg", null),
                ViewerImage("https://example.test/three.jpg", "Third")
            ),
            images
        )
    }

    @Test
    fun `an article without images yields no viewer`() {
        assertEquals(
            emptyList<ViewerImage>(),
            viewerImages(
                heroUrl = null,
                heroAlt = "Story",
                blocks = listOf(ContentBlock.Paragraph(listOf(Span("Words"))))
            )
        )
    }

    private fun image(url: String, alt: String) = ContentBlock.Image(
        url = url,
        alt = alt,
        width = null,
        height = null,
        caption = null,
        href = null
    )
}
