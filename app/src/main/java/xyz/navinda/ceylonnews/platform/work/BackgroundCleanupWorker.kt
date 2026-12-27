package xyz.navinda.ceylonnews.platform.work

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ListenableWorker.Result
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import xyz.navinda.ceylonnews.data.catalog.CatalogStore
import xyz.navinda.ceylonnews.data.catalog.cleanPendingCards
import xyz.navinda.ceylonnews.data.store.CleanupReport
import xyz.navinda.ceylonnews.data.store.StoreCleanup

/**
 * Applies the storage rules and pending reprocessing daily, then cleans one batch of
 * stored cards that a recipe change left dirty. Cleanup takes the exclusive store lock
 * itself and steps aside while a feed or article screen is open.
 */
@HiltWorker
class BackgroundCleanupWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted parameters: WorkerParameters,
    private val cleanup: StoreCleanup,
    private val catalog: CatalogStore
) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        if (!BackgroundJobRules.mayRun(BackgroundJob.CLEANUP, BackgroundConditions())) {
            return Result.success()
        }
        return cleanupResult(
            cleanupPass(
                run = { cleanup.run() },
                cleanCards = { catalog.cleanPendingCards() }
            )
        )
    }
}

/**
 * Runs one storage pass and, when the pass was not held back by an open screen, one batch
 * of card cleaning. Batches left over are finished by later passes. A failing batch is
 * ignored so it cannot turn a finished storage pass into a retry.
 */
internal suspend fun cleanupPass(
    run: suspend () -> CleanupReport,
    cleanCards: suspend () -> Int
): CleanupReport {
    val report = run()
    if (report.ran && !report.stoppedWhileOpen) {
        optionalBackgroundWork { cleanCards() }
    }
    return report
}

/**
 * A pass that could not run, or that stopped because a screen opened, asks for a retry
 * with backoff instead of reporting success and waiting a whole day.
 */
internal fun cleanupResult(report: CleanupReport): Result =
    if (!report.ran || report.stoppedWhileOpen) Result.retry() else Result.success()
