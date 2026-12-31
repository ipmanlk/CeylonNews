package xyz.navinda.ceylonnews.ui.settings

import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsCallsTest {
    @Test
    fun `cancellation is rethrown instead of becoming a failure`() = runTest {
        var cancelled = false
        try {
            guardedSettingsCall { throw CancellationException("leaving settings") }
        } catch (_: CancellationException) {
            cancelled = true
        }

        assertTrue(cancelled)
    }

    @Test
    fun `an ordinary failure becomes no value`() = runTest {
        assertNull(guardedSettingsCall<String> { throw IOException("offline") })
        assertEquals("ok", guardedSettingsCall { "ok" })
    }
}
