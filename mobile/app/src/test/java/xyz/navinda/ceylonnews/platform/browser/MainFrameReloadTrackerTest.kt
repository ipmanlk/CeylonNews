package xyz.navinda.ceylonnews.platform.browser

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MainFrameReloadTrackerTest {
    @Test
    fun `same url repeated three times inside the window is a reload storm`() {
        val tracker = MainFrameReloadTracker()

        assertFalse(tracker.isReloadStorm("https://news.example/story", 100))
        assertFalse(tracker.isReloadStorm("https://news.example/story", 500))
        assertTrue(tracker.isReloadStorm("https://news.example/story", 1_000))
    }

    @Test
    fun `different url or expired window resets the counter`() {
        val tracker = MainFrameReloadTracker()

        assertFalse(tracker.isReloadStorm("https://news.example/story", 100))
        assertFalse(tracker.isReloadStorm("https://news.example/next", 200))
        assertFalse(tracker.isReloadStorm("https://news.example/next", 300))
        assertFalse(tracker.isReloadStorm("https://news.example/next", 5_201))
        assertFalse(tracker.isReloadStorm("https://news.example/next", 5_300))
    }
}
