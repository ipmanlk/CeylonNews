package xyz.navinda.ceylonnews.platform.work

import android.content.Context
import android.net.ConnectivityManager
import android.os.BatteryManager
import android.os.StatFs
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ListenableWorker.Result
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import xyz.navinda.ceylonnews.data.repository.ArchiveReason
import xyz.navinda.ceylonnews.data.repository.RefreshCoordinator
import xyz.navinda.ceylonnews.data.settings.SettingsRepository

/** Walks older pages on unmetered power while the app is in the background. */
@HiltWorker
class ArchiveWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted parameters: WorkerParameters,
    private val coordinator: RefreshCoordinator,
    private val settings: SettingsRepository
) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        if (!mayArchive(applicationContext)) return Result.success()
        val current = settings.current()
        if (!current.preloadArticles) return Result.success()
        val language = current.language ?: return Result.success()
        val reason = if (coordinator.hasPendingGap(language)) {
            ArchiveReason.Gap
        } else {
            ArchiveReason.Depth
        }
        val archived = coordinator.archive(
            language = language,
            sourceIds = current.sourcesFor(language)?.toSet(),
            reason = reason,
            foreground = false,
            maxPages = MAX_PAGES
        )
        if (archived.isFailure) return Result.retry()
        return Result.success()
    }

    private fun mayArchive(context: Context): Boolean {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        if (connectivity.restrictBackgroundStatus ==
            ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED
        ) {
            return false
        }
        val battery = context.getSystemService(BatteryManager::class.java)
        val level = battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val status = battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_STATUS)
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        if (!charging) return false
        if (level in 0..14) return false
        return StatFs(context.filesDir.absolutePath).availableBytes >= MIN_AVAILABLE_BYTES
    }

    private companion object {
        const val MAX_PAGES = 2
        const val MIN_AVAILABLE_BYTES = 500L * 1024 * 1024
    }
}
