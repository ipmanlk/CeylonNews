package xyz.navinda.ceylonnews.platform.work

import androidx.work.NetworkType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The rules each job checks before it works, the cutover gate, and the work requests
 * that carry those rules to WorkManager.
 */
class BackgroundJobRulesTest {
    @Test
    fun `the cutover switch off stops every job`() {
        BackgroundJob.entries.forEach { job ->
            assertFalse(
                BackgroundJobRules.mayRun(job, BackgroundConditions(), enabled = false)
            )
        }
    }

    @Test
    fun `the cutover switch on lets an allowed job run`() {
        assertTrue(
            BackgroundJobRules.mayRun(BackgroundJob.REFRESH, BackgroundConditions(), enabled = true)
        )
        assertFalse(
            BackgroundJobRules.mayRun(
                BackgroundJob.REFRESH,
                BackgroundConditions(networkReady = false),
                enabled = true
            )
        )
    }

    @Test
    fun `refresh needs a connection and follows the mobile data setting`() {
        assertFalse(
            BackgroundJobRules.shouldRun(
                BackgroundJob.REFRESH,
                BackgroundConditions(networkReady = false, allowMobileData = true)
            )
        )
        assertTrue(
            BackgroundJobRules.shouldRun(
                BackgroundJob.REFRESH,
                BackgroundConditions(metered = true, allowMobileData = true)
            )
        )
        assertFalse(
            BackgroundJobRules.shouldRun(
                BackgroundJob.REFRESH,
                BackgroundConditions(metered = true, allowMobileData = false)
            )
        )
        assertTrue(
            BackgroundJobRules.shouldRun(
                BackgroundJob.REFRESH,
                BackgroundConditions(metered = false, allowMobileData = false)
            )
        )
    }

    @Test
    fun `prefetch needs preload on and every device allowance`() {
        val allowed = BackgroundConditions(
            networkReady = true,
            metered = false,
            dataSaverOn = false,
            batteryLow = false,
            storageLow = false,
            preloadArticles = true
        )
        assertTrue(BackgroundJobRules.shouldRun(BackgroundJob.PREFETCH, allowed))
        assertFalse(
            BackgroundJobRules.shouldRun(
                BackgroundJob.PREFETCH,
                allowed.copy(preloadArticles = false)
            )
        )
        assertFalse(
            BackgroundJobRules.shouldRun(BackgroundJob.PREFETCH, allowed.copy(metered = true))
        )
        assertFalse(
            BackgroundJobRules.shouldRun(BackgroundJob.PREFETCH, allowed.copy(dataSaverOn = true))
        )
        assertFalse(
            BackgroundJobRules.shouldRun(BackgroundJob.PREFETCH, allowed.copy(batteryLow = true))
        )
        assertFalse(
            BackgroundJobRules.shouldRun(BackgroundJob.PREFETCH, allowed.copy(storageLow = true))
        )
        assertFalse(
            BackgroundJobRules.shouldRun(BackgroundJob.PREFETCH, allowed.copy(networkReady = false))
        )
    }

    @Test
    fun `cleanup always runs`() {
        assertTrue(
            BackgroundJobRules.shouldRun(
                BackgroundJob.CLEANUP,
                BackgroundConditions(
                    networkReady = false,
                    dataSaverOn = true,
                    batteryLow = true,
                    storageLow = true
                )
            )
        )
    }

    @Test
    fun `the refresh interval is clamped between the allowed bounds`() {
        assertEquals(30, BackgroundJobRules.refreshIntervalMinutes(1))
        assertEquals(30, BackgroundJobRules.refreshIntervalMinutes(30))
        assertEquals(120, BackgroundJobRules.refreshIntervalMinutes(120))
        assertEquals(180, BackgroundJobRules.refreshIntervalMinutes(600))
    }

    @Test
    fun `every job has its own work name`() {
        assertEquals(
            BackgroundJob.entries.size,
            BackgroundJob.entries.map { it.workName }.toSet().size
        )
    }

    @Test
    fun `the new path owns refresh, refresh now, prefetch and cleanup but not the catalog`() {
        assertEquals(
            setOf(
                "background-refresh",
                "background-refresh-now",
                "background-prefetch",
                "background-cleanup"
            ),
            BackgroundJob.entries.map { it.workName }.toSet()
        )
    }

    @Test
    fun `refresh work follows the network setting`() {
        assertEquals(
            NetworkType.CONNECTED,
            BackgroundWorkScheduler.refreshConstraints(allowMobileData = true).requiredNetworkType
        )
        assertEquals(
            NetworkType.UNMETERED,
            BackgroundWorkScheduler.refreshConstraints(allowMobileData = false).requiredNetworkType
        )
    }

    @Test
    fun `prefetch work waits for an unmetered network a charged battery and free space`() {
        val constraints = BackgroundWorkScheduler.prefetchConstraints()

        assertEquals(NetworkType.UNMETERED, constraints.requiredNetworkType)
        assertTrue(constraints.requiresBatteryNotLow())
        assertTrue(constraints.requiresStorageNotLow())
    }
}
