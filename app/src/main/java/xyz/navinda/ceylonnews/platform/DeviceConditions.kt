package xyz.navinda.ceylonnews.platform

import android.content.Context
import android.net.ConnectivityManager
import android.os.BatteryManager
import android.os.StatFs
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first
import xyz.navinda.ceylonnews.data.settings.UserSettings
import xyz.navinda.ceylonnews.platform.work.BackgroundConditions

/** Reads the device state the background jobs check before they work. */
@Singleton
class DeviceConditions @Inject constructor(
    @ApplicationContext private val context: Context,
    private val network: NetworkStatus
) {
    internal suspend fun read(settings: UserSettings): BackgroundConditions {
        val battery = context.getSystemService(BatteryManager::class.java)
        val level = battery?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: 100
        val status = battery?.getIntProperty(BatteryManager.BATTERY_PROPERTY_STATUS) ?: 0
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        return BackgroundConditions(
            networkReady = network.isOnline.first(),
            metered = network.isMetered(),
            dataSaverOn = connectivity?.restrictBackgroundStatus ==
                ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED,
            batteryLow = level in 0..14 && !charging,
            storageLow = StatFs(context.filesDir.absolutePath).availableBytes <
                MIN_AVAILABLE_BYTES,
            allowMobileData = settings.allowMobileData,
            preloadArticles = settings.preloadArticles
        )
    }

    private companion object {
        const val MIN_AVAILABLE_BYTES = 500L * 1024 * 1024
    }
}
