package xyz.navinda.ceylonnews.platform.work

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ListenableWorker.Result
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import xyz.navinda.ceylonnews.data.store.CleanupReport
import xyz.navinda.ceylonnews.data.store.StoreCleanup

/**
 * Applies the storage rules and pending reprocessing daily. Cleanup takes the exclusive
 * store lock itself and steps aside while a feed or article screen is open.
 */
@HiltWorker
class BackgroundCleanupWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted parameters: WorkerParameters,
    private val cleanup: StoreCleanup
) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        if (!BackgroundWorkCutover.ENABLED) return Result.success()
        if (!BackgroundJobRules.mayRun(BackgroundJob.CLEANUP, BackgroundConditions())) {
            return Result.success()
        }
        return cleanupResult(cleanup.run())
    }
}

/**
 * A pass that could not run, or that stopped because a screen opened, asks for a retry
 * with backoff instead of reporting success and waiting a whole day.
 */
internal fun cleanupResult(report: CleanupReport): Result =
    if (!report.ran || report.stoppedWhileOpen) Result.retry() else Result.success()
