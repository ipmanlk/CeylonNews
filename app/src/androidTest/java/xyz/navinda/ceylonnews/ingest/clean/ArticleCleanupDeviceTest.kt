package xyz.navinda.ceylonnews.ingest.clean

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ArticleCleanupDeviceTest {
    @Test
    fun templateCountersCleanWithAndroidRegexEngine() {
        val cleaned = ArticleCleanup.cleanText(
            "- 20 09 2026 - 12:34 - {{hitsCtrl.values.hits}} views - .. " +
                "Useful reporting with enough detail."
        )

        assertEquals("Useful reporting with enough detail.", cleaned)

        val html = ArticleCleanup.cleanHtml(
            "<p><span>- {{hitsCtrl.values.hits}} views</span>Useful reporting.</p>",
            "Headline",
            "https://news.example/story"
        )

        assertFalse(html.contains("hitsCtrl"))
        assertTrue(html.contains("Useful reporting."))
    }
}
