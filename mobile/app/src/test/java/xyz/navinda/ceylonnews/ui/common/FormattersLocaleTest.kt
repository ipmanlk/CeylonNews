package xyz.navinda.ceylonnews.ui.common

import java.time.Month
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The date-localization contract: absolute dates render month and weekday
 * names in the requested locale instead of hardcoded English.
 */
class FormattersLocaleTest {
    private val zone = ZoneId.of("UTC")
    private val september = 1_788_393_600_000L

    @Test
    fun `english keeps its full date`() {
        assertEquals(
            "September 3, 2026",
            Formatters.ingestDate(september, zone, Locale.ENGLISH)
        )
    }

    @Test
    fun `sinhala renders its month name`() {
        val month = Month.SEPTEMBER.getDisplayName(TextStyle.FULL, SINHALA)

        assertTrue(
            "expected $month in ${Formatters.ingestDate(september, zone, SINHALA)}",
            Formatters.ingestDate(september, zone, SINHALA).contains(month)
        )
    }

    @Test
    fun `tamil renders its month name`() {
        val month = Month.SEPTEMBER.getDisplayName(TextStyle.FULL, TAMIL)

        assertTrue(
            "expected $month in ${Formatters.ingestDate(september, zone, TAMIL)}",
            Formatters.ingestDate(september, zone, TAMIL).contains(month)
        )
    }

    @Test
    fun `old relative dates localize their month`() {
        val old = september - 30L * 86_400_000L

        assertTrue(
            Formatters.relativeDateLabel(old, zone, SINHALA).contains(
                Month.AUGUST.getDisplayName(TextStyle.SHORT, SINHALA)
            )
        )
        assertTrue(
            Formatters.relativeDateLabel(old, zone, TAMIL).contains(
                Month.AUGUST.getDisplayName(TextStyle.SHORT, TAMIL)
            )
        )
    }

    @Test
    fun `the header day names its weekday per locale`() {
        assertTrue(Formatters.headerDate(september, zone, Locale.ENGLISH).contains("THURSDAY"))
        assertTrue(
            Formatters.headerDate(september, zone, SINHALA).contains(
                java.time.DayOfWeek.THURSDAY.getDisplayName(TextStyle.FULL, SINHALA)
                    .uppercase(SINHALA)
            )
        )
    }

    private companion object {
        val SINHALA: Locale = Locale.forLanguageTag("si")
        val TAMIL: Locale = Locale.forLanguageTag("ta")
    }
}
