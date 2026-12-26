package xyz.navinda.ceylonnews.platform.work

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequest
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import xyz.navinda.ceylonnews.data.catalog.CatalogUpdateTrigger

/**
 * Enqueues catalog update checks on one WorkManager periodic job and immediate unique
 * work for app open, on-demand and recipe-failure triggers. Retries use WorkManager's
 * exponential backoff and no other timer.
 */
object CatalogUpdateScheduler {
    const val BACKGROUND_INTERVAL_HOURS = 12L
    const val RETRY_BACKOFF_MINUTES = 15L

    private const val PERIODIC_WORK = "catalog-update-periodic"
    private const val APP_OPEN_WORK = "catalog-update-app-open"
    private const val ON_DEMAND_WORK = "catalog-update-on-demand"
    private const val RECIPE_FAILURE_WORK = "catalog-update-recipe-failure"

    fun schedulePeriodic(context: Context) {
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            PERIODIC_WORK,
            periodicWorkPolicy(),
            periodicRequest()
        )
    }

    /** Cancels every scheduled catalog update, including retries waiting on backoff. */
    fun cancelAll(context: Context) {
        val manager = WorkManager.getInstance(context)
        manager.cancelUniqueWork(PERIODIC_WORK)
        manager.cancelUniqueWork(APP_OPEN_WORK)
        manager.cancelUniqueWork(ON_DEMAND_WORK)
        manager.cancelUniqueWork(RECIPE_FAILURE_WORK)
    }

    fun checkOnAppOpen(context: Context) {
        checkOnAppOpen(context, due = true)
    }

    fun checkOnAppOpen(context: Context, due: Boolean) {
        enqueueImmediate(context, APP_OPEN_WORK, CatalogUpdateTrigger.APP_OPEN, due)
    }

    fun checkOnDemand(context: Context) {
        enqueueImmediate(context, ON_DEMAND_WORK, CatalogUpdateTrigger.ON_DEMAND, due = true)
    }

    /** Called after a pipeline has three recipe failures; the updater throttles to six hours. */
    fun checkAfterRecipeFailure(context: Context) {
        enqueueImmediate(
            context,
            RECIPE_FAILURE_WORK,
            CatalogUpdateTrigger.RECIPE_FAILURE,
            due = true
        )
    }

    internal fun periodicRequest(): PeriodicWorkRequest =
        PeriodicWorkRequestBuilder<CatalogUpdateWorker>(
            BACKGROUND_INTERVAL_HOURS,
            TimeUnit.HOURS
        )
            .setBackoffCriteria(
                BackoffPolicy.EXPONENTIAL,
                RETRY_BACKOFF_MINUTES,
                TimeUnit.MINUTES
            )
            .setConstraints(connectedConstraints())
            .setInputData(triggerData(CatalogUpdateTrigger.BACKGROUND))
            .build()

    internal fun immediateRequest(trigger: CatalogUpdateTrigger): OneTimeWorkRequest =
        OneTimeWorkRequestBuilder<CatalogUpdateWorker>()
            .setBackoffCriteria(
                BackoffPolicy.EXPONENTIAL,
                RETRY_BACKOFF_MINUTES,
                TimeUnit.MINUTES
            )
            .setConstraints(connectedConstraints())
            .setInputData(triggerData(trigger))
            .build()

    internal fun connectedConstraints(): Constraints = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.CONNECTED)
        .build()

    internal fun triggerData(trigger: CatalogUpdateTrigger): Data =
        workDataOf(CatalogUpdateWorker.TRIGGER_KEY to trigger.name)

    internal fun periodicWorkPolicy(): ExistingPeriodicWorkPolicy =
        ExistingPeriodicWorkPolicy.KEEP

    internal fun immediateWorkPolicy(
        existing: List<WorkInfo.State>,
        trigger: CatalogUpdateTrigger,
        due: Boolean
    ): ExistingWorkPolicy {
        if (existing.any { it == WorkInfo.State.RUNNING || it == WorkInfo.State.BLOCKED }) {
            return ExistingWorkPolicy.KEEP
        }
        if (existing.none { it == WorkInfo.State.ENQUEUED }) return ExistingWorkPolicy.KEEP
        val replaceWaiting = trigger == CatalogUpdateTrigger.ON_DEMAND ||
            (trigger == CatalogUpdateTrigger.APP_OPEN && due)
        return if (replaceWaiting) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP
    }

    private val schedulerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val enqueueMutex = Mutex()

    private fun enqueueImmediate(
        context: Context,
        name: String,
        trigger: CatalogUpdateTrigger,
        due: Boolean
    ) {
        if (!due && trigger == CatalogUpdateTrigger.APP_OPEN) return
        val applicationContext = context.applicationContext
        schedulerScope.launch {
            enqueueMutex.withLock {
                val manager = WorkManager.getInstance(applicationContext)
                val states = try {
                    manager.getWorkInfosForUniqueWork(name).get().map { it.state }
                } catch (error: Exception) {
                    null
                }
                val policy = if (states == null) {
                    ExistingWorkPolicy.KEEP
                } else {
                    immediateWorkPolicy(states, trigger, due)
                }
                manager.enqueueUniqueWork(name, policy, immediateRequest(trigger))
            }
        }
    }
}
