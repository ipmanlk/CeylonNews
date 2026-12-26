package xyz.navinda.ceylonnews.platform.work

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit
import xyz.navinda.ceylonnews.data.settings.UserSettings

/**
 * Enqueues the recipe-driven refresh, prefetch and cleanup jobs, and hands the catalog
 * check to the existing catalog scheduler. Every job has one unique name, so changing a
 * setting updates the scheduled request instead of adding a second one. The catalog job
 * runs on its own 12-hour period, which an app start keeps rather than replaces.
 */
internal object BackgroundWorkScheduler {
    fun scheduleAll(context: Context, settings: UserSettings) {
        if (!BackgroundWorkCutover.ENABLED) {
            cancelNew(context)
            return
        }
        cancelLegacy(context)
        scheduleRefresh(context, settings, update = false)
        scheduleCleanup(context)
        CatalogUpdateScheduler.schedulePeriodic(context)
    }

    /** Updates the periodic refresh at once when the interval or network rule changes. */
    fun scheduleRefresh(context: Context, settings: UserSettings, update: Boolean) {
        if (!BackgroundWorkCutover.ENABLED) return
        val request = refreshRequest(settings)
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            BackgroundJob.REFRESH.workName,
            if (update) {
                ExistingPeriodicWorkPolicy.UPDATE
            } else {
                ExistingPeriodicWorkPolicy.KEEP
            },
            request
        )
    }

    fun scheduleCleanup(context: Context) {
        if (!BackgroundWorkCutover.ENABLED) return
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            BackgroundJob.CLEANUP.workName,
            ExistingPeriodicWorkPolicy.KEEP,
            cleanupRequest()
        )
    }

    /**
     * Runs a refresh at once, for the language choice, a Setting change or the first
     * start. The unique name replaces an earlier wait, so a reader's request never queues
     * behind another one.
     */
    fun enqueueRefreshNow(context: Context, allowMobileData: Boolean = true) {
        if (!BackgroundWorkCutover.ENABLED) return
        WorkManager.getInstance(context).enqueueUniqueWork(
            BackgroundJob.REFRESH_NOW.workName,
            ExistingWorkPolicy.REPLACE,
            refreshNowRequest(allowMobileData)
        )
    }

    /** Queues one prefetch pass after a refresh, without adding a second copy. */
    fun enqueuePrefetch(context: Context) {
        if (!BackgroundWorkCutover.ENABLED) return
        WorkManager.getInstance(context).enqueueUniqueWork(
            BackgroundJob.PREFETCH.workName,
            ExistingWorkPolicy.KEEP,
            prefetchRequest()
        )
    }

    /** Drops a queued prefetch when the reader turns preloading off. */
    fun cancelPrefetch(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(BackgroundJob.PREFETCH.workName)
    }

    /** Cancels the jobs the new path owns, for a reset or when the switch stays off. */
    fun cancelNew(context: Context) {
        val manager = WorkManager.getInstance(context)
        BackgroundJob.entries.forEach { job -> manager.cancelUniqueWork(job.workName) }
    }

    /**
     * Cancels every job the old path owns, including the archive walk. The catalog jobs
     * belong to the new path and keep their period, so only a reset stops them.
     */
    fun cancelLegacy(context: Context) {
        RefreshWorkScheduler.cancelAll(context)
    }

    internal fun refreshRequest(settings: UserSettings) =
        PeriodicWorkRequestBuilder<BackgroundRefreshWorker>(
            BackgroundJobRules.refreshIntervalMinutes(settings.refreshIntervalMinutes).toLong(),
            TimeUnit.MINUTES
        )
            .setInitialDelay((0..15).random().toLong(), TimeUnit.MINUTES)
            .setBackoffCriteria(
                BackoffPolicy.EXPONENTIAL,
                BackgroundJobRules.RETRY_BACKOFF_MINUTES,
                TimeUnit.MINUTES
            )
            .setConstraints(refreshConstraints(settings.allowMobileData))
            .build()

    internal fun refreshNowRequest(allowMobileData: Boolean) =
        OneTimeWorkRequestBuilder<BackgroundRefreshWorker>()
            .setBackoffCriteria(
                BackoffPolicy.EXPONENTIAL,
                BackgroundJobRules.RETRY_BACKOFF_MINUTES,
                TimeUnit.MINUTES
            )
            .setConstraints(refreshConstraints(allowMobileData))
            .build()

    internal fun prefetchRequest() =
        OneTimeWorkRequestBuilder<BackgroundPrefetchWorker>()
            .setBackoffCriteria(
                BackoffPolicy.EXPONENTIAL,
                BackgroundJobRules.RETRY_BACKOFF_MINUTES,
                TimeUnit.MINUTES
            )
            .setConstraints(prefetchConstraints())
            .build()

    internal fun cleanupRequest() =
        PeriodicWorkRequestBuilder<BackgroundCleanupWorker>(
            BackgroundJobRules.CLEANUP_INTERVAL_HOURS,
            TimeUnit.HOURS
        )
            .setInitialDelay((0..120).random().toLong(), TimeUnit.MINUTES)
            .setBackoffCriteria(
                BackoffPolicy.EXPONENTIAL,
                BackgroundJobRules.RETRY_BACKOFF_MINUTES,
                TimeUnit.MINUTES
            )
            .build()

    internal fun refreshConstraints(allowMobileData: Boolean): Constraints =
        Constraints.Builder()
            .setRequiredNetworkType(
                if (allowMobileData) NetworkType.CONNECTED else NetworkType.UNMETERED
            )
            .build()

    internal fun prefetchConstraints(): Constraints = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.UNMETERED)
        .setRequiresBatteryNotLow(true)
        .setRequiresStorageNotLow(true)
        .build()
}
