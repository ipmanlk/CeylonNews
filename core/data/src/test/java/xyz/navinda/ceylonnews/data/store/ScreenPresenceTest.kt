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
    fun `a feed handle keeps screens open until it closes`() {
        ScreenPresence.feedOpened()
        assertTrue(ScreenPresence.anyOpen())

        ScreenPresence.feedClosed()
        assertFalse(ScreenPresence.anyOpen())
    }

    @Test
    fun `an article handle counts until it closes`() {
        ScreenPresence.articleOpened()
        assertTrue(ScreenPresence.anyOpen())
        ScreenPresence.articleClosed()
        assertFalse(ScreenPresence.anyOpen())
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
    fun `a feed kept in the background stops counting after the pause grace`() {
        ScreenPresence.feedOpened()
        ScreenPresence.appBackgroundedAt(NOW)

        assertTrue(ScreenPresence.anyOpenAt(NOW + ScreenPresence.PAUSE_GRACE_MILLIS))
        assertFalse(ScreenPresence.anyOpenAt(NOW + ScreenPresence.PAUSE_GRACE_MILLIS + 1))
    }

    @Test
    fun `a visible app makes a paused feed count again`() {
        ScreenPresence.feedOpened()
        ScreenPresence.appBackgroundedAt(NOW)
        assertFalse(ScreenPresence.anyOpenAt(NOW + ScreenPresence.PAUSE_GRACE_MILLIS + 1))

        ScreenPresence.appForegrounded()

        assertTrue(ScreenPresence.anyOpenAt(NOW + ScreenPresence.PAUSE_GRACE_MILLIS + 1))
    }

    @Test
    fun `an article kept in the background stops counting too`() {
        ScreenPresence.articleOpened()
        ScreenPresence.appBackgroundedAt(NOW)

        assertTrue(ScreenPresence.anyOpenAt(NOW + ScreenPresence.PAUSE_GRACE_MILLIS))
        assertFalse(ScreenPresence.anyOpenAt(NOW + ScreenPresence.PAUSE_GRACE_MILLIS + 1))
    }

    private companion object {
        const val NOW = 1_700_000_000_000L
    }
}
