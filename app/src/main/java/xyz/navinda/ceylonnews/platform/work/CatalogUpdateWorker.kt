package xyz.navinda.ceylonnews.platform.work

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ListenableWorker.Result
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import xyz.navinda.ceylonnews.data.catalog.CatalogStore
import xyz.navinda.ceylonnews.data.catalog.CatalogUpdateResult
import xyz.navinda.ceylonnews.data.catalog.CatalogUpdateTrigger
import xyz.navinda.ceylonnews.data.catalog.CatalogUpdater
import xyz.navinda.ceylonnews.data.catalog.cleanPendingCards

/**
 * Runs one catalog update check, then one batch of stored cards that a recipe change left
 * dirty, and asks WorkManager to retry with its own backoff only when the failure is one
 * that another attempt could fix.
 */
@HiltWorker
class CatalogUpdateWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted parameters: WorkerParameters,
    private val updater: CatalogUpdater,
    private val catalog: CatalogStore
) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val trigger = CatalogUpdateTrigger.parse(inputData.getString(TRIGGER_KEY))
            ?: CatalogUpdateTrigger.ON_DEMAND
        return catalogCheckResult(
            check = { updater.check(trigger, retry = runAttemptCount > 0) },
            cleanCards = { catalog.cleanPendingCards() }
        )
    }

    internal companion object {
        const val TRIGGER_KEY = "catalog-update-trigger"
    }
}

/**
 * The check, then one card-cleaning batch so a bundle that changed recipes is applied to
 * stored stories without waiting for the daily pass. Cleaning failures are ignored.
 */
internal suspend fun catalogCheckResult(
    check: suspend () -> CatalogUpdateResult,
    cleanCards: suspend () -> Int
): Result {
    val outcome = check()
    optionalBackgroundWork { cleanCards() }
    return if (catalogRetryNeeded(outcome)) Result.retry() else Result.success()
}

internal fun catalogRetryNeeded(outcome: CatalogUpdateResult): Boolean =
    outcome is CatalogUpdateResult.Failed && outcome.retryable
