package xyz.navinda.ceylonnews.data.repository

import org.junit.Assert.assertEquals
import org.junit.Test

class RefreshBackoffTest {
    @Test
    fun `refresh retry delay doubles and caps at six hours`() {
        assertEquals(15 * MINUTE, RefreshBackoff.delayMillis(0))
        assertEquals(30 * MINUTE, RefreshBackoff.delayMillis(1))
        assertEquals(60 * MINUTE, RefreshBackoff.delayMillis(2))
        assertEquals(6 * HOUR, RefreshBackoff.delayMillis(5))
        assertEquals(6 * HOUR, RefreshBackoff.delayMillis(20))
    }

    @Test
    fun `retry delays run fifteen minutes, then double, and stop at six hours`() {
        val minutes = (0..6).map { RefreshBackoff.delayMillis(it) / MINUTE }

        assertEquals(listOf(15L, 30L, 60L, 120L, 240L, 360L, 360L), minutes)
    }

    private companion object {
        const val MINUTE = 60_000L
        const val HOUR = 60 * MINUTE
    }
}
