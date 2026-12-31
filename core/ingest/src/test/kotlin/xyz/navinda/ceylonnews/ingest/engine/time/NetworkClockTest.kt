package xyz.navinda.ceylonnews.ingest.engine.time

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Test

class NetworkClockTest {
    private val phoneNow = Instant.parse("2026-12-04T12:00:00Z")

    @Test
    fun `one wrong host does not move the app clock`() {
        val server = phoneNow.plusSeconds(86_400)
        val clock = NetworkClock().observe("news.example", server, phoneNow)

        assertEquals(0L, clock.offsetMillis)
        assertEquals(phoneNow, clock.now(phoneNow))
    }

    @Test
    fun `two hosts do not move the app clock`() {
        val server = phoneNow.plusSeconds(86_400)
        val clock = NetworkClock()
            .observe("a.example", server, phoneNow)
            .observe("b.example", server, phoneNow)

        assertEquals(0L, clock.offsetMillis)
        assertEquals(phoneNow, clock.now(phoneNow))
    }

    @Test
    fun `three hosts over ten minutes correct the app clock`() {
        val server = phoneNow.plusSeconds(86_400)
        val clock = NetworkClock()
            .observe("a.example", server, phoneNow)
            .observe("b.example", server, phoneNow)
            .observe("c.example", server, phoneNow)

        assertEquals(86_400_000L, clock.offsetMillis)
        assertEquals(server, clock.now(phoneNow))
    }

    @Test
    fun `ten minutes exactly keeps the phone clock`() {
        val clock = NetworkClock()
            .observe("a.example", phoneNow.plusSeconds(600), phoneNow)
            .observe("b.example", phoneNow.plusSeconds(600), phoneNow)
            .observe("c.example", phoneNow.plusSeconds(600), phoneNow)

        assertEquals(0L, clock.offsetMillis)
        assertEquals(phoneNow, clock.now(phoneNow))
    }

    @Test
    fun `the median ignores one wrong host`() {
        val clock = NetworkClock()
            .observe("a.example", phoneNow.plusSeconds(3_600), phoneNow)
            .observe("b.example", phoneNow.plusSeconds(3_600), phoneNow)
            .observe("c.example", phoneNow.plusSeconds(43_200), phoneNow)

        assertEquals(3_600_000L, clock.offsetMillis)
        assertEquals(phoneNow.plusSeconds(3_600), clock.now(phoneNow))
    }

    @Test
    fun `each answer is judged by its own date header`() {
        val clock = NetworkClock().observe("other.example", phoneNow.minusSeconds(86_400), phoneNow)
        val header = phoneNow.plusSeconds(600)

        assertEquals(header, clock.answerNow(header, phoneNow))
        assertEquals(phoneNow, clock.answerNow(null, phoneNow))
    }

    @Test
    fun `a shared copy is judged by its date plus age but relative times keep the date`() {
        val server = phoneNow.plusSeconds(3_600)
        val header = server.minusSeconds(120)
        val clock = NetworkClock()
            .observe("a.example", header, phoneNow, ageSeconds = 120)
            .observe("b.example", header, phoneNow, ageSeconds = 120)
            .observe("c.example", header, phoneNow, ageSeconds = 120)

        assertEquals(3_600_000L, clock.offsetMillis)
        assertEquals(header, clock.answerNow(header, phoneNow))
        assertEquals(server, clock.now(phoneNow))
    }
}
