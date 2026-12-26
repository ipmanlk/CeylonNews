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

/** Enqueues unique feed and body work with the network conditions each needs. */
object RefreshWorkScheduler {
    private const val FEED_REFRESH = "feed-refresh"
    private const val FEED_REFRESH_NOW = "feed-refresh-now"
    private const val BODY_PREFETCH = "body-prefetch"
    private const val SOURCE_BUNDLE_UPDATE = "source-bundle-update"
    private const val ARCHIVE_BACKFILL = "archive-backfill"
    private const val RETRY_BACKOFF_MINUTES = 15L

    /**
     * Schedules the periodic feed refresh. An app start keeps the existing
     * schedule so opening the app cannot keep postponing the next run; changing
     * a setting updates the request with the new interval or network rule.
     */
    fun schedulePeriodic(
        context: Context,
        intervalMinutes: Int = DEFAULT_INTERVAL_MINUTES,
        allowMobileData: Boolean = true,
        update: Boolean = false
    ) {
        if (BackgroundWorkCutover.ENABLED) return
        val request = PeriodicWorkRequestBuilder<FeedRefreshWorker>(
            intervalMinutes.toLong(),
            TimeUnit.MINUTES
        )
            .setInitialDelay((0..15).random().toLong(), TimeUnit.MINUTES)
            .setBackoffCriteria(
                BackoffPolicy.EXPONENTIAL,
                RETRY_BACKOFF_MINUTES,
                TimeUnit.MINUTES
            )
            .setConstraints(feedConstraints(allowMobileData))
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            FEED_REFRESH,
            periodicWorkPolicy(update),
            request
        )
    }

    fun enqueueImmediate(context: Context) {
        if (BackgroundWorkCutover.ENABLED) {
            BackgroundWorkScheduler.enqueueRefreshNow(context)
            return
        }
        val request = OneTimeWorkRequestBuilder<FeedRefreshWorker>()
            .setBackoffCriteria(
                BackoffPolicy.EXPONENTIAL,
                RETRY_BACKOFF_MINUTES,
                TimeUnit.MINUTES
            )
            .setConstraints(connectedConstraints())
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            FEED_REFRESH_NOW,
            immediateWorkPolicy(),
            request
        )
    }

    fun enqueueArchive(context: Context) {
        if (BackgroundWorkCutover.ENABLED) return
        val request = OneTimeWorkRequestBuilder<ArchiveWorker>()
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.UNMETERED)
                    .setRequiresCharging(true)
                    .setRequiresStorageNotLow(true)
                    .build()
            )
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            ARCHIVE_BACKFILL,
            ExistingWorkPolicy.REPLACE,
            request
        )
    }

    fun enqueueBodyPrefetch(context: Context) {
        if (BackgroundWorkCutover.ENABLED) return
        val request = OneTimeWorkRequestBuilder<BodyPrefetchWorker>()
            .setConstraints(bodyPrefetchConstraints())
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            BODY_PREFETCH,
            bodyPrefetchWorkPolicy(),
            request
        )
    }

    fun cancelSourceBundleUpdates(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(SOURCE_BUNDLE_UPDATE)
    }

    /** Cancels every feed, prefetch, bundle and archive job the old path owns. */
    fun cancelAll(context: Context) {
        val manager = WorkManager.getInstance(context)
        listOf(
            FEED_REFRESH,
            FEED_REFRESH_NOW,
            BODY_PREFETCH,
            SOURCE_BUNDLE_UPDATE,
            ARCHIVE_BACKFILL
        ).forEach { name -> manager.cancelUniqueWork(name) }
    }

    fun scheduleSourceBundleUpdates(context: Context) {
        if (BackgroundWorkCutover.ENABLED) return
        val request = PeriodicWorkRequestBuilder<SourceBundleUpdateWorker>(
            24,
            TimeUnit.HOURS
        )
            .setInitialDelay((0..120).random().toLong(), TimeUnit.MINUTES)
            .setConstraints(connectedConstraints())
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            SOURCE_BUNDLE_UPDATE,
            ExistingPeriodicWorkPolicy.KEEP,
            request
        )
    }

    internal fun bodyPrefetchConstraints() = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.UNMETERED)
        .setRequiresBatteryNotLow(true)
        .setRequiresStorageNotLow(true)
        .build()

    internal fun connectedConstraints() = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.CONNECTED)
        .build()

    internal fun periodicWorkPolicy(update: Boolean) =
        if (update) ExistingPeriodicWorkPolicy.UPDATE else ExistingPeriodicWorkPolicy.KEEP

    internal fun immediateWorkPolicy() = ExistingWorkPolicy.REPLACE

    internal fun bodyPrefetchWorkPolicy() = ExistingWorkPolicy.REPLACE

    internal fun feedConstraints(allowMobileData: Boolean) = Constraints.Builder()
        .setRequiredNetworkType(
            if (allowMobileData) NetworkType.CONNECTED else NetworkType.UNMETERED
        )
        .build()

    private const val DEFAULT_INTERVAL_MINUTES = 60
}
