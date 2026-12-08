package xyz.navinda.ceylonnews.ui.home

import org.junit.Assert.assertEquals
import org.junit.Test

class HomeClockTest {
    @Test
    fun `the home clock waits for the next minute boundary`() {
        assertEquals(60_000L, nextHomeClockDelay(0L))
        assertEquals(59_999L, nextHomeClockDelay(1L))
        assertEquals(1L, nextHomeClockDelay(59_999L))
        assertEquals(60_000L, nextHomeClockDelay(60_000L))
    }
}
