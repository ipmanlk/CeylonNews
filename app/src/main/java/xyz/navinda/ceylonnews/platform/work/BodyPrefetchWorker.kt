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
import xyz.navinda.ceylonnews.data.repository.BodyPrefetchCoordinator
import xyz.navinda.ceylonnews.data.settings.SettingsRepository

/** Fills missing article bodies only while the device can afford background work. */
@HiltWorker
class BodyPrefetchWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted parameters: WorkerParameters,
    private val coordinator: BodyPrefetchCoordinator,
    private val settings: SettingsRepository
) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        if (!mayPrefetch(applicationContext)) return Result.success()
        val current = settings.current()
        if (!current.preloadArticles) return Result.success()
        val language = current.language ?: return Result.success()
        val result = coordinator.prefetch(language)
        return if (result.isSuccess) Result.success() else Result.retry()
    }

    private fun mayPrefetch(context: Context): Boolean {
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
        if (level in 0..14 && !charging) return false
        return StatFs(context.filesDir.absolutePath).availableBytes >= MIN_AVAILABLE_BYTES
    }

    private companion object {
        const val MIN_AVAILABLE_BYTES = 500L * 1024 * 1024
    }
}
