package xyz.navinda.ceylonnews.ui.common.feed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The pull-to-refresh contract: the drag is compared with the threshold in the
 * same pixel unit, and a release cannot start a second refresh while the first
 * is still running.
 */
class PullToRefreshTest {
    @Test
    fun `the threshold is measured in the same pixels as the drag`() {
        assertEquals(0f, refreshFraction(0f, 210f), 0.001f)
        assertEquals(0.5f, refreshFraction(105f, 210f), 0.001f)
        assertEquals(1f, refreshFraction(210f, 210f), 0.001f)
        assertEquals(1f, refreshFraction(420f, 210f), 0.001f)
    }

    @Test
    fun `a release below the threshold does not refresh`() {
        assertFalse(canStartRefresh(pullPx = 209f, thresholdPx = 210f, refreshing = false))
        assertTrue(canStartRefresh(pullPx = 210f, thresholdPx = 210f, refreshing = false))
    }

    @Test
    fun `a running refresh cannot be started again`() {
        assertFalse(canStartRefresh(pullPx = 420f, thresholdPx = 210f, refreshing = true))
        assertFalse(canStartRefresh(pullPx = 420f, thresholdPx = 0f, refreshing = false))
    }
}
