package xyz.navinda.ceylonnews.ui.article

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        assertTrue(playableInline("https://example.test/clip.webm"))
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
            "https://www.youtube.com/embed/dQw4w9WgXcQ" to "dQw4w9WgXcQ",
            "https://www.youtube-nocookie.com/embed/dQw4w9WgXcQ" to "dQw4w9WgXcQ",
            "https://youtu.be/dQw4w9WgXcQ" to "dQw4w9WgXcQ",
            "https://www.youtube.com/shorts/dQw4w9WgXcQ" to "dQw4w9WgXcQ",
            "https://m.youtube.com/watch?v=dQw4w9WgXcQ" to "dQw4w9WgXcQ"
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
            "not a url",
            ""
        )
        rejected.forEach { url ->
            assertNull("for $url", youtubeVideoId(url))
        }
    }
}
