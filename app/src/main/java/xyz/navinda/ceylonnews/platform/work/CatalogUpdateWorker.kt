package xyz.navinda.ceylonnews.platform.work

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ListenableWorker.Result
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import xyz.navinda.ceylonnews.data.catalog.CatalogUpdateResult
import xyz.navinda.ceylonnews.data.catalog.CatalogUpdateTrigger
import xyz.navinda.ceylonnews.data.catalog.CatalogUpdater

/**
 * Runs one catalog update check and asks WorkManager to retry with its own backoff only
 * when the failure is one that another attempt could fix.
 */
@HiltWorker
class CatalogUpdateWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted parameters: WorkerParameters,
    private val updater: CatalogUpdater
) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val trigger = CatalogUpdateTrigger.parse(inputData.getString(TRIGGER_KEY))
            ?: CatalogUpdateTrigger.ON_DEMAND
        val outcome = updater.check(trigger, retry = runAttemptCount > 0)
        return if (catalogRetryNeeded(outcome)) Result.retry() else Result.success()
    }

    internal companion object {
        const val TRIGGER_KEY = "catalog-update-trigger"
    }
}

internal fun catalogRetryNeeded(outcome: CatalogUpdateResult): Boolean =
    outcome is CatalogUpdateResult.Failed && outcome.retryable
