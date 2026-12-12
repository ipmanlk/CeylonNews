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
import xyz.navinda.ceylonnews.platform.notifications.NewStoryNotifier
import xyz.navinda.ceylonnews.widget.HeadlinesWidget

/** Refreshes the selected language feed while the device has network access. */
@HiltWorker
class FeedRefreshWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted parameters: WorkerParameters,
    private val coordinator: RefreshCoordinator,
    private val settings: SettingsRepository,
    private val storageBudget: StorageBudgetManager,
    private val newStoryNotifier: NewStoryNotifier
) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        storageBudget.enforce()
        val current = settings.current()
        val language = current.language ?: return Result.success()
        val refreshed = coordinator.refresh(
            language = language,
            sourceIds = current.sourcesFor(language)?.toSet()
        )
        val report = refreshed.getOrElse { return Result.retry() }
        val attempted = report.sourcesVisited - report.sourcesSkipped
        if (attempted > 0 && report.failures.size >= attempted) {
            return Result.retry()
        }
        newStoryNotifier.notifyIfEnabled(language)
        HeadlinesWidget.refresh(applicationContext)
        if (current.preloadArticles) {
            RefreshWorkScheduler.enqueueBodyPrefetch(applicationContext)
            RefreshWorkScheduler.enqueueArchive(applicationContext)
        }
        return Result.success()
    }
}
