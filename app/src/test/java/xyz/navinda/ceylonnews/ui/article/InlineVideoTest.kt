package xyz.navinda.ceylonnews.ui.article

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The embed routing contract: a direct media file plays through Media3, a
 * YouTube link plays through the embedded YouTube player, and anything else
 * stays a link tile.
 */
class InlineVideoTest {
    @Test
    fun `direct media files play inline`() {
        assertTrue(playableInline("https://example.test/clip.mp4"))
        assertTrue(playableInline("https://example.test/clip." + "mp4".uppercase() + "?token=abc"))
        assertTrue(playableInline("https://example.test/stream.m3u8"))
        assertTrue(playableInline("https://example.test/stream.mpd"))
        assertTrue(playableInline("https://example.test/clip.webm"))
        assertTrue(playableInline("https://example.test/clip.mov"))
        assertTrue(playableInline("https://example.test/clip.m4v"))
        assertTrue(playableInline("https://example.test/clip.mp4#t=10"))
    }

    @Test
    fun `provider pages are not direct files`() {
        assertFalse(playableInline("https://www.youtube.com/watch?v=abc"))
        assertFalse(playableInline("https://youtu.be/abc"))
        assertFalse(playableInline("https://www.facebook.com/watch/?v=abc"))
        assertFalse(playableInline("https://example.test/article/1"))
        assertFalse(playableInline(""))
    }

    @Test
    fun `youtube ids are read from every player shape`() {
        val cases = listOf(
            "https://www.youtube.com/watch?v=dQw4w9WgXcQ" to "dQw4w9WgXcQ",
            "https://www.youtube.com/watch?list=PLrAXtmErZgOeiKm4&v=dQw4w9WgXcQ&feature=share" to
                "dQw4w9WgXcQ",
            "https://www.youtube.com/watch/?v=dQw4w9WgXcQ" to "dQw4w9WgXcQ",
            "https://www.youtube.com/watch?app=desktop&v=dQw4w9WgXcQ&si=share" to
                "dQw4w9WgXcQ",
            "https://www.youtube.com/watch?feature=share&v=dQw4w9WgXcQ&t=1m2s" to
                "dQw4w9WgXcQ",
            "https://www.youtube.com/embed/dQw4w9WgXcQ" to "dQw4w9WgXcQ",
            "https://www.youtube.com/embed/dQw4w9WgXcQ?autoplay=1&start=30&origin=app" to
                "dQw4w9WgXcQ",
            "https://www.youtube-nocookie.com/embed/dQw4w9WgXcQ?start=30" to "dQw4w9WgXcQ",
            "https://www.youtube-nocookie.com/watch?v=dQw4w9WgXcQ" to "dQw4w9WgXcQ",
            "https://youtu.be/dQw4w9WgXcQ" to "dQw4w9WgXcQ",
            "https://youtu.be/dQw4w9WgXcQ?si=share&t=30" to "dQw4w9WgXcQ",
            "https://www.youtube.com/shorts/dQw4w9WgXcQ?feature=share" to "dQw4w9WgXcQ",
            "https://www.youtube.com/live/dQw4w9WgXcQ?si=share" to "dQw4w9WgXcQ",
            "https://www.youtube.com/v/dQw4w9WgXcQ?version=3&loop=1" to "dQw4w9WgXcQ",
            "https://www.youtube.com/e/dQw4w9WgXcQ?start=15" to "dQw4w9WgXcQ",
            "https://www.youtube.com/embed?videoId=dQw4w9WgXcQ&autoplay=1" to "dQw4w9WgXcQ",
            "https://m.youtube.com/watch?v=dQw4w9WgXcQ" to "dQw4w9WgXcQ",
            "https://music.youtube.com/watch?v=dQw4w9WgXcQ" to "dQw4w9WgXcQ"
        )
        cases.forEach { (url, expected) ->
            assertEquals("for $url", expected, youtubeVideoId(url))
        }
    }

    @Test
    fun `lookalike and malformed hosts carry no youtube id`() {
        val rejected = listOf(
            "https://notyoutube.com/watch?v=dQw4w9WgXcQ",
            "https://youtube.com.evil.test/watch?v=dQw4w9WgXcQ",
            "https://www.youtube.com/playlist?list=PLrAXtmErZgOeiKm4",
            "https://www.youtube.com/watch?v=",
            "https://vimeo.com/123456",
            "https://www.facebook.com/watch/?v=123",
            "https://www.youtube.com/watch?v=abc123",
            "https://www.youtube.com/watch?v=abc123456789",
            "not a url",
            ""
        )
        rejected.forEach { url ->
            assertNull("for $url", youtubeVideoId(url))
        }
    }

    @Test
    fun `media loads only near the viewport`() {
        assertTrue(isNearViewport(top = 0f, bottom = 100f, viewportHeight = 1_000, margin = 1_000))
        assertTrue(
            isNearViewport(top = 1_900f, bottom = 2_000f, viewportHeight = 1_000, margin = 1_000)
        )
        assertTrue(
            isNearViewport(top = -1_000f, bottom = -900f, viewportHeight = 1_000, margin = 1_000)
        )
        assertFalse(
            isNearViewport(top = 2_001f, bottom = 2_100f, viewportHeight = 1_000, margin = 1_000)
        )
        assertFalse(
            isNearViewport(top = -1_101f, bottom = -1_001f, viewportHeight = 1_000, margin = 1_000)
        )
    }

    @Test
    fun `vimeo pages resolve to the provider player`() {
        assertEquals(
            "https://player.vimeo.com/video/123",
            providerEmbedUrl("https://vimeo.com/123")
        )
        assertEquals(
            "https://player.vimeo.com/video/123",
            providerEmbedUrl("https://player.vimeo.com/video/123")
        )
        assertEquals("123", vimeoVideoId("https://vimeo.com/123"))
        assertNull(vimeoVideoId("https://vimeo.com/channels/news"))
        assertNull(vimeoVideoId("https://example.test/123"))
    }

    @Test
    fun `provider pages pass through unchanged`() {
        val facebook = "https://www.facebook.com/plugins/video.php?href=x&show_text=false"
        assertEquals(facebook, providerEmbedUrl(facebook))
        assertEquals(
            "https://example.test/clip.mp4",
            providerEmbedUrl("https://example.test/clip.mp4")
        )
    }

    @Test
    fun `only official https provider players reach the webview`() {
        assertEquals(
            "https://player.vimeo.com/video/123",
            safeProviderEmbedUrl("https://vimeo.com/123")
        )
        assertNotNull(
            safeProviderEmbedUrl(
                "https://www.facebook.com/plugins/video.php?href=x&show_text=false"
            )
        )
        assertNull(safeProviderEmbedUrl("https://example.test/clip.mp4"))
        assertNull(safeProviderEmbedUrl("javascript:alert(1)"))
        assertNull(safeProviderEmbedUrl("http://example.test/embed"))
    }
}
