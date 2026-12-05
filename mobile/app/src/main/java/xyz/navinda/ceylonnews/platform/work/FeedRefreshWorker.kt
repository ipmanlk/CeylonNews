package xyz.navinda.ceylonnews.platform.work

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ListenableWorker.Result
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import xyz.navinda.ceylonnews.data.repository.RefreshCoordinator
import xyz.navinda.ceylonnews.data.repository.StorageBudgetManager
import xyz.navinda.ceylonnews.data.settings.SettingsRepository
import xyz.navinda.ceylonnews.widget.HeadlinesWidget

/** Refreshes the selected language feed while the device has network access. */
@HiltWorker
class FeedRefreshWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted parameters: WorkerParameters,
    private val coordinator: RefreshCoordinator,
    private val settings: SettingsRepository,
    private val storageBudget: StorageBudgetManager
) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        storageBudget.enforce()
        val current = settings.current()
        val language = current.language ?: return Result.success()
        val refreshed = coordinator.refresh(
            language = language,
            sourceIds = current.sourcesFor(language)?.toSet()
        )
        if (refreshed.isFailure) return Result.retry()
        HeadlinesWidget.refresh(applicationContext)
        RefreshWorkScheduler.enqueueBodyPrefetch(applicationContext)
        if (current.archiveAutoFill && coordinator.hasPendingGap(language)) {
            RefreshWorkScheduler.enqueueArchive(applicationContext)
        }
        return Result.success()
    }
}
