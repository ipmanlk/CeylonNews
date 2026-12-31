package xyz.navinda.ceylonnews.ui.article

import android.os.Build
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The gallery-save contract: file names carry a slug of the source URL plus
 * the save time, and only API 28 needs the legacy write permission.
 */
class GallerySaverTest {
    @Test
    fun `names carry the url slug and the save time`() {
        assertEquals(
            "flooded-street-1700000000000.jpg",
            galleryDisplayName("https://example.test/flooded-street.jpg", 1_700_000_000_000)
        )
    }

    @Test
    fun `names survive query strings and missing slugs`() {
        assertEquals(
            "photo-1000.jpg",
            galleryDisplayName("https://example.test/photo.png?width=800", 1_000)
        )
        assertEquals(
            "image-1000.jpg",
            galleryDisplayName("https://example.test/", 1_000)
        )
    }

    @Test
    fun `only api 28 needs the legacy write permission`() {
        assertTrue(needsGalleryPermission(Build.VERSION_CODES.P))
        assertFalse(needsGalleryPermission(Build.VERSION_CODES.Q))
        assertFalse(needsGalleryPermission(Build.VERSION_CODES.VANILLA_ICE_CREAM))
    }
}
