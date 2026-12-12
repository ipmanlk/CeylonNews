package xyz.navinda.ceylonnews.platform.work

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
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
        if (!refreshAllowed(current.allowMobileData, isMetered())) return Result.success()
        val language = current.language ?: return Result.success()
        val refreshed = coordinator.refresh(
            language = language,
            sourceIds = current.sourcesFor(language)?.toSet(),
            includeBodies = false
        )
        val report = refreshed.getOrElse { return Result.retry() }
        if (report.completeFailure) return Result.retry()
        newStoryNotifier.notifyIfEnabled(language)
        HeadlinesWidget.refresh(applicationContext)
        if (current.preloadArticles) {
            RefreshWorkScheduler.enqueueBodyPrefetch(applicationContext)
            RefreshWorkScheduler.enqueueArchive(applicationContext)
        }
        return Result.success()
    }

    private fun isMetered(): Boolean {
        val manager = applicationContext.getSystemService(ConnectivityManager::class.java)
            ?: return false
        val capabilities = manager.getNetworkCapabilities(manager.activeNetwork) ?: return false
        return !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }
}

/** A background refresh may use the current connection only when the reader allows it. */
internal fun refreshAllowed(allowMobileData: Boolean, metered: Boolean): Boolean =
    allowMobileData || !metered
