package xyz.navinda.ceylonnews.ui.common

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.R

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SourceOutageStringsTest {
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Test
    fun `english outage messages use plain source language`() {
        assertEquals(
            "No new stories since Tuesday",
            context.getString(R.string.source_outage_since, "Tuesday")
        )
        assertEquals(
            "Stories from this source aren't available right now",
            context.getString(R.string.source_outage_never_worked)
        )
    }
}
