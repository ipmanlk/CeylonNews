package xyz.navinda.ceylonnews.ingest.engine.time

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Test

class NetworkClockTest {
    private val phoneNow = Instant.parse("2026-12-04T12:00:00Z")

    @Test
    fun `a difference over ten minutes corrects the app clock`() {
        val server = phoneNow.plusSeconds(86_400)
        val clock = NetworkClock().observe("news.example", server, phoneNow)

        assertEquals(86_400_000L, clock.offsetMillis)
        assertEquals(server, clock.now(phoneNow))
    }

    @Test
    fun `ten minutes exactly keeps the phone clock`() {
        val clock = NetworkClock()
            .observe("a.example", phoneNow.plusSeconds(600), phoneNow)
            .observe("b.example", phoneNow.plusSeconds(600), phoneNow)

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
        assertEquals(clock.now(phoneNow), clock.answerNow(null, phoneNow))
    }
}
