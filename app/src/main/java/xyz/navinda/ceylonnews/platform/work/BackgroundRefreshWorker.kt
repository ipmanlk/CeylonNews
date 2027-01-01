package xyz.navinda.ceylonnews.platform.work

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ListenableWorker.Result
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import xyz.navinda.ceylonnews.data.feed.RefreshRequest
import xyz.navinda.ceylonnews.data.feed.RefreshService
import xyz.navinda.ceylonnews.data.settings.SettingsRepository
import xyz.navinda.ceylonnews.data.settings.SourceSettingsCatalog
import xyz.navinda.ceylonnews.data.store.StoreWork
import xyz.navinda.ceylonnews.platform.DeviceConditions
import xyz.navinda.ceylonnews.platform.notifications.NewStoryAlertNotifier
import xyz.navinda.ceylonnews.widget.HeadlinesWidget

/**
 * Runs the recipe-driven refresh while the app is closed, then updates alerts and the
 * widget. The store is shared with the other background jobs, so a refresh and a
 * cleanup never write over each other.
 */
@HiltWorker
class BackgroundRefreshWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted parameters: WorkerParameters,
    private val refresh: RefreshService,
    private val settings: SettingsRepository,
    private val catalog: SourceSettingsCatalog,
    private val conditions: DeviceConditions,
    private val alerts: NewStoryAlertNotifier
) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val current = settings.current()
        val active = catalog.state.value ?: catalog.load()
        val language = current.language ?: return Result.success()
        if (!BackgroundJobRules.mayRun(
                BackgroundJob.REFRESH,
                conditions.read(current)
            )
        ) {
            return Result.success()
        }
        val report = StoreWork.shared {
            refresh.refresh(
                RefreshRequest(
                    language = language,
                    sourceIds = current.sourcesFor(language, active.recommended),
                    foreground = false
                )
            )
        }
        optionalBackgroundWork { alerts.notify(language) }
        optionalBackgroundWork { HeadlinesWidget.refresh(applicationContext) }
        if (report.completeFailure) return Result.retry()
        if (current.preloadArticles) {
            BackgroundWorkScheduler.enqueuePrefetch(applicationContext)
        }
        return Result.success()
    }
}
