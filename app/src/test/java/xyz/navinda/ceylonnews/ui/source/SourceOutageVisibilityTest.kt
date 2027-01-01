package xyz.navinda.ceylonnews.ui.source

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.data.health.SourceOutage

class SourceOutageVisibilityTest {
    @Test
    fun `outage note is shown only when available and online`() {
        assertTrue(shouldShowSourceOutage(SourceFeedUiState(outage = SourceOutage.NeverWorked)))
        assertFalse(shouldShowSourceOutage(SourceFeedUiState()))
        assertFalse(
            shouldShowSourceOutage(
                SourceFeedUiState(outage = SourceOutage.NeverWorked, networkOnline = false)
            )
        )
    }
}
