package xyz.navinda.ceylonnews.data.store

import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenPresenceTest {
    @After
    fun clear() {
        ScreenPresence.clear()
    }

    @Test
    fun `a feed or an article screen keeps the store open until it closes`() {
        for ((name, open, close) in SCREENS) {
            open()
            assertTrue(name, ScreenPresence.anyOpen())
            close()
            assertFalse(name, ScreenPresence.anyOpen())
        }
    }

    @Test
    fun `an extra close never hides a screen that is still open`() {
        ScreenPresence.feedOpened()
        ScreenPresence.feedOpened()
        ScreenPresence.feedClosed()

        assertTrue(ScreenPresence.anyOpen())
        ScreenPresence.feedClosed()
        ScreenPresence.feedClosed()
        assertFalse(ScreenPresence.anyOpen())
    }

    @Test
    fun `a feed or an article kept in the background stops counting after the pause grace`() {
        for ((name, open, _) in SCREENS) {
            ScreenPresence.clear()
            open()
            ScreenPresence.appBackgroundedAt(NOW)

            assertTrue(name, ScreenPresence.anyOpenAt(NOW + ScreenPresence.PAUSE_GRACE_MILLIS))
            assertFalse(
                name,
                ScreenPresence.anyOpenAt(NOW + ScreenPresence.PAUSE_GRACE_MILLIS + 1)
            )
        }
    }

    @Test
    fun `a visible app makes a paused feed count again`() {
        ScreenPresence.feedOpened()
        ScreenPresence.appBackgroundedAt(NOW)
        assertFalse(ScreenPresence.anyOpenAt(NOW + ScreenPresence.PAUSE_GRACE_MILLIS + 1))

        ScreenPresence.appForegrounded()

        assertTrue(ScreenPresence.anyOpenAt(NOW + ScreenPresence.PAUSE_GRACE_MILLIS + 1))
    }

    private companion object {
        const val NOW = 1_700_000_000_000L

        /** Each kind of screen with its open and close calls; feeds and articles count apart. */
        val SCREENS = listOf(
            Triple("feed", ScreenPresence::feedOpened, ScreenPresence::feedClosed),
            Triple("article", ScreenPresence::articleOpened, ScreenPresence::articleClosed)
        )
    }
}
