package xyz.navinda.ceylonnews.ui.article

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The inline-playback contract: direct media files play inside the article,
 * provider pages keep the external-open fallback.
 */
class InlineVideoTest {
    @Test
    fun `direct media files play inline`() {
        assertTrue(playableInline("https://example.test/clip.mp4"))
        assertTrue(playableInline("https://example.test/clip." + "mp4".uppercase() + "?token=abc"))
        assertTrue(playableInline("https://example.test/stream.m3u8"))
        assertTrue(playableInline("https://example.test/clip.webm"))
    }

    @Test
    fun `provider pages keep the fallback`() {
        assertFalse(playableInline("https://www.youtube.com/watch?v=abc"))
        assertFalse(playableInline("https://youtu.be/abc"))
        assertFalse(playableInline("https://www.facebook.com/watch/?v=abc"))
        assertFalse(playableInline("https://example.test/article/1"))
        assertFalse(playableInline(""))
    }
}
