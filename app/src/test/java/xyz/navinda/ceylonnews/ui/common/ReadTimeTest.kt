package xyz.navinda.ceylonnews.ui.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The read-time contract: a stored body count wins over the excerpt, each
 * language reads at its own speed, fractions round up to whole minutes with a
 * one-minute floor, and nothing renders without any text.
 */
class ReadTimeTest {
    @Test
    fun `english reads fastest`() {
        assertEquals(2, readMinutes("en", 400, null))
    }

    @Test
    fun `sinhala and tamil read slower`() {
        assertEquals(3, readMinutes("si", 400, null))
        assertEquals(3, readMinutes("ta", 400, null))
    }

    @Test
    fun `an unknown language falls back to english speed`() {
        assertEquals(2, readMinutes("xx", 400, null))
        assertEquals(2, readMinutes(null, 400, null))
    }

    @Test
    fun `fractions round up with a one-minute floor`() {
        assertEquals(1, readMinutes("en", 10, null))
        assertEquals(2, readMinutes("en", 201, null))
        assertEquals(1, readMinutes("en", 200, null))
    }

    @Test
    fun `the excerpt fills in for a missing body`() {
        assertEquals(1, readMinutes("en", null, words(30)))
    }

    @Test
    fun `the body wins over the excerpt`() {
        assertEquals(2, readMinutes("en", 400, words(30)))
    }

    @Test
    fun `no text means no estimate`() {
        assertNull(readMinutes("en", null, null))
        assertNull(readMinutes("en", null, "  "))
    }

    private fun words(count: Int) = List(count) { "word" }.joinToString(" ")
}
