package xyz.navinda.ceylonnews.ui.common

import java.time.DayOfWeek
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale
import org.junit.Assert.assertTrue
import org.junit.Test

/** The header date renders its weekday name in the requested locale. */
class FormattersLocaleTest {
    private val zone = ZoneId.of("UTC")
    private val september = 1_788_393_600_000L

    @Test
    fun `the header day names its weekday per locale`() {
        assertTrue(Formatters.headerDate(september, zone, Locale.ENGLISH).contains("THURSDAY"))
        assertTrue(
            Formatters.headerDate(september, zone, SINHALA).contains(
                DayOfWeek.THURSDAY.getDisplayName(TextStyle.FULL, SINHALA).uppercase(SINHALA)
            )
        )
    }

    private companion object {
        val SINHALA: Locale = Locale.forLanguageTag("si")
    }
}
