package xyz.navinda.ceylonnews.platform

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageClientTest {
    @Test
    fun `avif is asked for only where the phone can read it`() {
        assertFalse(acceptedImageFormats(30).contains("avif"))
        assertTrue(acceptedImageFormats(31).contains("avif"))
        assertTrue(acceptedImageFormats(28).contains("webp"))
    }

    @Test
    fun `images may redirect`() {
        assertTrue(imageClient().followRedirects)
    }
}
