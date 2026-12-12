package xyz.navinda.ceylonnews.ui.licenses

import org.junit.Assert.assertEquals
import org.junit.Test

/** Licence display removes terminal wrapping without changing the words. */
class LicenseTextTest {
    @Test
    fun `leading indentation and hard wraps become one paragraph`() {
        val body = """
            |        Apache License
            |    Version 2.0, January 2004
            |  http://www.apache.org/licenses/
        """.trimMargin()

        assertEquals(
            "Apache License Version 2.0, January 2004 http://www.apache.org/licenses/",
            reflowLicense(body)
        )
    }

    @Test
    fun `blank lines keep paragraph boundaries`() {
        val body = "First paragraph\nwrapped here.\n\nSecond paragraph."

        assertEquals(
            "First paragraph wrapped here.\n\nSecond paragraph.",
            reflowLicense(body)
        )
    }

    @Test
    fun `internal spacing is collapsed`() {
        assertEquals(
            "\"License\" shall mean the terms.",
            reflowLicense("   \"License\"    shall mean the terms.   ")
        )
    }
}
