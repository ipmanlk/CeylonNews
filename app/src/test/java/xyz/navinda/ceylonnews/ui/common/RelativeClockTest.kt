package xyz.navinda.ceylonnews.ui.common

import org.junit.Assert.assertEquals
import org.junit.Test

class RelativeClockTest {
    @Test
    fun `the clock waits for the next minute boundary`() {
        assertEquals(60_000L, nextRelativeClockDelay(0L))
        assertEquals(59_999L, nextRelativeClockDelay(1L))
        assertEquals(1L, nextRelativeClockDelay(59_999L))
        assertEquals(60_000L, nextRelativeClockDelay(60_000L))
    }
}
