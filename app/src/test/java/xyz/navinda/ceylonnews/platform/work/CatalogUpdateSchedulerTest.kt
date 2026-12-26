package xyz.navinda.ceylonnews.platform.work

import androidx.work.BackoffPolicy
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.WorkInfo
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.data.catalog.CatalogUpdateTrigger

class CatalogUpdateSchedulerTest {
    @Test
    fun `periodic check runs every twelve hours with connected network`() {
        val request = CatalogUpdateScheduler.periodicRequest()
        val spec = request.workSpec

        assertTrue(spec.isPeriodic)
        assertEquals(
            TimeUnit.HOURS.toMillis(CatalogUpdateScheduler.BACKGROUND_INTERVAL_HOURS),
            spec.intervalDuration
        )
        assertEquals(NetworkType.CONNECTED, spec.constraints.requiredNetworkType)
        assertFalse(spec.constraints.requiresBatteryNotLow())
        assertEquals(BackoffPolicy.EXPONENTIAL, spec.backoffPolicy)
        assertEquals(
            TimeUnit.MINUTES.toMillis(CatalogUpdateScheduler.RETRY_BACKOFF_MINUTES),
            spec.backoffDelayDuration
        )
        assertEquals(
            CatalogUpdateTrigger.BACKGROUND.name,
            spec.input.getString(CatalogUpdateWorker.TRIGGER_KEY)
        )
    }

    @Test
    fun `immediate checks carry their trigger and the one workmanager backoff`() {
        for (trigger in listOf(
            CatalogUpdateTrigger.APP_OPEN,
            CatalogUpdateTrigger.ON_DEMAND,
            CatalogUpdateTrigger.RECIPE_FAILURE
        )) {
            val request = CatalogUpdateScheduler.immediateRequest(trigger)
            val spec = request.workSpec

            assertFalse(spec.isPeriodic)
            assertEquals(NetworkType.CONNECTED, spec.constraints.requiredNetworkType)
            assertEquals(BackoffPolicy.EXPONENTIAL, spec.backoffPolicy)
            assertEquals(
                TimeUnit.MINUTES.toMillis(CatalogUpdateScheduler.RETRY_BACKOFF_MINUTES),
                spec.backoffDelayDuration
            )
            assertEquals(
                trigger.name,
                spec.input.getString(CatalogUpdateWorker.TRIGGER_KEY)
            )
        }
    }

    @Test
    fun `periodic work is kept and running or blocked immediate work is never replaced`() {
        assertEquals(
            ExistingPeriodicWorkPolicy.KEEP,
            CatalogUpdateScheduler.periodicWorkPolicy()
        )
        for (trigger in CatalogUpdateTrigger.entries) {
            assertEquals(
                ExistingWorkPolicy.KEEP,
                CatalogUpdateScheduler.immediateWorkPolicy(
                    listOf(WorkInfo.State.RUNNING),
                    trigger,
                    due = true
                )
            )
            assertEquals(
                ExistingWorkPolicy.KEEP,
                CatalogUpdateScheduler.immediateWorkPolicy(
                    listOf(WorkInfo.State.BLOCKED),
                    trigger,
                    due = true
                )
            )
            assertEquals(
                ExistingWorkPolicy.KEEP,
                CatalogUpdateScheduler.immediateWorkPolicy(
                    listOf(WorkInfo.State.RUNNING, WorkInfo.State.ENQUEUED),
                    trigger,
                    due = true
                )
            )
        }
    }

    @Test
    fun `waiting work is replaced only for due app open or on demand`() {
        assertEquals(
            ExistingWorkPolicy.REPLACE,
            CatalogUpdateScheduler.immediateWorkPolicy(
                listOf(WorkInfo.State.ENQUEUED),
                CatalogUpdateTrigger.APP_OPEN,
                due = true
            )
        )
        assertEquals(
            ExistingWorkPolicy.KEEP,
            CatalogUpdateScheduler.immediateWorkPolicy(
                listOf(WorkInfo.State.ENQUEUED),
                CatalogUpdateTrigger.APP_OPEN,
                due = false
            )
        )
        assertEquals(
            ExistingWorkPolicy.REPLACE,
            CatalogUpdateScheduler.immediateWorkPolicy(
                listOf(WorkInfo.State.ENQUEUED),
                CatalogUpdateTrigger.ON_DEMAND,
                due = true
            )
        )
        assertEquals(
            ExistingWorkPolicy.KEEP,
            CatalogUpdateScheduler.immediateWorkPolicy(
                listOf(WorkInfo.State.ENQUEUED),
                CatalogUpdateTrigger.RECIPE_FAILURE,
                due = true
            )
        )
        assertEquals(
            ExistingWorkPolicy.KEEP,
            CatalogUpdateScheduler.immediateWorkPolicy(
                emptyList(),
                CatalogUpdateTrigger.ON_DEMAND,
                due = true
            )
        )
    }
}
