package xyz.navinda.ceylonnews.ui.common

import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class SourceOutageTextTest {
    @Test
    fun `recent refresh uses localized weekday`() {
        val zone = ZoneId.systemDefault()
        val now = Instant.parse("2026-06-10T12:00:00Z").toEpochMilli()
        val lastOk = Instant.parse("2026-06-08T12:00:00Z").toEpochMilli()

        assertEquals(
            "Monday",
            sourceOutageDate(lastOk, now, Locale.US)
        )
    }

    @Test
    fun `older refresh uses localized short date`() {
        val now = Instant.parse("2026-06-20T12:00:00Z").toEpochMilli()
        val lastOk = Instant.parse("2026-06-08T12:00:00Z").toEpochMilli()

        assertEquals(
            Formatters.shortDate(lastOk, locale = Locale.US),
            sourceOutageDate(lastOk, now, Locale.US)
        )
    }
}
