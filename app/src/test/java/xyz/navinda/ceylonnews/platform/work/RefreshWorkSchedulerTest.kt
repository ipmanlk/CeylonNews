package xyz.navinda.ceylonnews.platform.work

import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RefreshWorkSchedulerTest {
    @Test
    fun `feed refresh follows the mobile data preference`() {
        assertEquals(
            NetworkType.CONNECTED,
            RefreshWorkScheduler.feedConstraints(allowMobileData = true).requiredNetworkType
        )
        assertEquals(
            NetworkType.UNMETERED,
            RefreshWorkScheduler.feedConstraints(allowMobileData = false).requiredNetworkType
        )
    }

    @Test
    fun `body prefetch requires unmetered network battery and storage`() {
        val constraints = RefreshWorkScheduler.bodyPrefetchConstraints()

        assertEquals(NetworkType.UNMETERED, constraints.requiredNetworkType)
        assertTrue(constraints.requiresBatteryNotLow())
        assertTrue(constraints.requiresStorageNotLow())
    }

    @Test
    fun `immediate feed refresh requires a connected network only`() {
        val constraints = RefreshWorkScheduler.connectedConstraints()

        assertEquals(NetworkType.CONNECTED, constraints.requiredNetworkType)
        assertFalse(constraints.requiresBatteryNotLow())
        assertFalse(constraints.requiresStorageNotLow())
    }

    @Test
    fun `a metered connection is rejected when mobile updates are off`() {
        assertFalse(refreshAllowed(allowMobileData = false, metered = true))
        assertTrue(refreshAllowed(allowMobileData = false, metered = false))
        assertTrue(refreshAllowed(allowMobileData = true, metered = true))
    }

    @Test
    fun `unique work keeps periodic work but replaces stale language refreshes`() {
        assertEquals(
            ExistingPeriodicWorkPolicy.KEEP,
            RefreshWorkScheduler.periodicWorkPolicy(update = false)
        )
        assertEquals(
            ExistingPeriodicWorkPolicy.UPDATE,
            RefreshWorkScheduler.periodicWorkPolicy(update = true)
        )
        assertEquals(ExistingWorkPolicy.REPLACE, RefreshWorkScheduler.immediateWorkPolicy())
        assertEquals(
            ExistingWorkPolicy.REPLACE,
            RefreshWorkScheduler.bodyPrefetchWorkPolicy()
        )
    }
}
