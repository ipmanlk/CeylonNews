package xyz.navinda.ceylonnews.platform

import android.content.Context
import android.net.ConnectivityManager
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first
import xyz.navinda.ceylonnews.data.settings.SettingsRepository
import xyz.navinda.ceylonnews.ingest.timeline.NetworkState

/**
 * Maps the connection and the reader's choices to the state a refresh, list or article
 * works under. One provider serves every caller, so a blocked or expensive connection
 * means the same thing everywhere.
 */
@Singleton
class PlatformNetworkState @Inject constructor(
    @ApplicationContext private val context: Context,
    private val network: NetworkStatus,
    private val settings: SettingsRepository
) {
    suspend fun read(): NetworkState = networkState(
        online = network.isOnline.first(),
        dataSaver = context.getSystemService(ConnectivityManager::class.java)
            ?.restrictBackgroundStatus == ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED,
        metered = network.isMetered(),
        allowMobileData = settings.current().allowMobileData
    )
}

/**
 * The state, in the order that decides which restriction the reader meets first. Data
 * Saver only limits metered connections, so Wi-Fi keeps loading while it is on.
 */
internal fun networkState(
    online: Boolean,
    dataSaver: Boolean,
    metered: Boolean,
    allowMobileData: Boolean
): NetworkState = when {
    !online -> NetworkState.OFFLINE
    metered && dataSaver -> NetworkState.DATA_SAVER
    metered && !allowMobileData -> NetworkState.MOBILE_DATA_OFF
    else -> NetworkState.READY
}
