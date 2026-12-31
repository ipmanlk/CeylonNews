package xyz.navinda.ceylonnews.platform

import android.app.Activity
import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.store.ScreenPresence

/** Leaving the last visible screen starts the background work and pauses screen presence. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class AppForegroundTrackerTest {
    private val context: Application = ApplicationProvider.getApplicationContext()

    @After
    fun tearDown() {
        ScreenPresence.clear()
        AppForegroundTracker.install(context)
    }

    @Test
    fun `the last visible screen stopping runs the background hook once`() {
        var calls = 0
        ScreenPresence.clear()
        AppForegroundTracker.install(context) { calls++ }
        val controller = Robolectric.buildActivity(Activity::class.java).setup()

        assertFalse(calls > 0)
        controller.pause().stop()
        controller.destroy()

        assertEquals(1, calls)
        assertFalse(AppForegroundTracker().isForeground)
    }
}
