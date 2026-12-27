package xyz.navinda.ceylonnews.ui.common

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.Instant
import java.time.Month
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Recent stories show relative time; older and date-only stories show a date. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "en-rUS")
class ArticleTimeLabelTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val now = Instant.parse("2026-12-05T12:00:00Z").toEpochMilli()
    private val zone = ZoneId.of("UTC")

    @Test
    fun `recent stories use relative time`() {
        assertEquals("Just now", label(now - 30_000))
        assertEquals("5 min ago", label(now - 5 * 60_000))
        assertEquals("3 hrs ago", label(now - 3 * 3_600_000))
        assertEquals("2 days ago", label(now - 2 * 86_400_000))
    }

    @Test
    fun `a story dated slightly in the future shows just now`() {
        assertEquals("Just now", label(now + 30_000))
    }

    @Test
    fun `an old story shows the date`() {
        assertEquals("Nov 5, 2026", label(now - 30L * 86_400_000))
    }

    @Test
    fun `a date-only story shows the day instead of relative time`() {
        assertEquals("Dec 5, 2026", label(now - 2 * 3_600_000, dateOnly = true))
    }

    @Test
    fun `an old story localizes its month name`() {
        val old = now - 30L * 86_400_000L
        val sinhala = Locale.forLanguageTag("si")
        val tamil = Locale.forLanguageTag("ta")

        assertTrue(
            "expected a Sinhala month in ${label(old, locale = sinhala)}",
            label(
                old,
                locale = sinhala
            ).contains(Month.NOVEMBER.getDisplayName(TextStyle.SHORT, sinhala))
        )
        assertTrue(
            "expected a Tamil month in ${label(old, locale = tamil)}",
            label(
                old,
                locale = tamil
            ).contains(Month.NOVEMBER.getDisplayName(TextStyle.SHORT, tamil))
        )
    }

    @Test
    fun `date only labels use the publisher zone`() {
        val display = ArticleTimeDisplay(
            timestamp = Instant.parse("2026-11-28T18:30:00Z").toEpochMilli(),
            dateOnly = true,
            zone = ZoneId.of("Asia/Colombo")
        )

        val text = articleTimeLabel(
            context = context,
            display = display,
            now = now,
            zone = null,
            locale = Locale.US
        )

        assertEquals("Nov 29, 2026", text)
    }

    private fun label(
        timestamp: Long,
        dateOnly: Boolean = false,
        locale: Locale = Locale.US
    ): String = articleTimeLabel(
        context = context,
        display = ArticleTimeDisplay(timestamp, dateOnly),
        now = now,
        zone = zone,
        locale = locale
    )
}
