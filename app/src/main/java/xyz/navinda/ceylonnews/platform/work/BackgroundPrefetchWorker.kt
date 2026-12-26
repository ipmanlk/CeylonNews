package xyz.navinda.ceylonnews.platform.work

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ListenableWorker.Result
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import xyz.navinda.ceylonnews.data.article.ArticleService
import xyz.navinda.ceylonnews.data.settings.SettingsRepository
import xyz.navinda.ceylonnews.data.store.StoreWork
import xyz.navinda.ceylonnews.platform.DeviceConditions

/** Fills missing and outdated article bodies after a refresh, on a network that can afford it. */
@HiltWorker
class BackgroundPrefetchWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted parameters: WorkerParameters,
    private val articles: ArticleService,
    private val settings: SettingsRepository,
    private val conditions: DeviceConditions
) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        if (!BackgroundWorkCutover.ENABLED) return Result.success()
        val current = settings.current()
        if (!BackgroundJobRules.mayRun(
                BackgroundJob.PREFETCH,
                conditions.read(current)
            )
        ) {
            return Result.success()
        }
        StoreWork.shared { articles.prefetch(foreground = false) }
        return Result.success()
    }
}
