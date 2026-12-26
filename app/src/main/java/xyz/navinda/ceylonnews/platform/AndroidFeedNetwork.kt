package xyz.navinda.ceylonnews.platform

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import androidx.core.content.ContextCompat
import xyz.navinda.ceylonnews.data.settings.SettingsRepository
import xyz.navinda.ceylonnews.ingest.timeline.NetworkState
import xyz.navinda.ceylonnews.ui.common.feed.FeedNetwork

/** Combines connectivity, the mobile-data preference and Data Saver into a feed state. */
@Singleton
class AndroidFeedNetwork @Inject constructor(
    @ApplicationContext private val context: Context,
    private val monitor: NetworkMonitor,
    private val settings: SettingsRepository
) : FeedNetwork {
    private val manager: ConnectivityManager? =
        context.getSystemService(ConnectivityManager::class.java)

    private val dataSaver: Flow<Boolean> = callbackFlow {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                trySend(dataSaverEnabled())
            }
        }
        ContextCompat.registerReceiver(
            context,
            receiver,
            IntentFilter(ConnectivityManager.ACTION_RESTRICT_BACKGROUND_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        trySend(dataSaverEnabled())
        awaitClose { context.unregisterReceiver(receiver) }
    }.distinctUntilChanged()

    override val state: StateFlow<NetworkState> =
        combine(
            monitor.isOnline,
            monitor.metered,
            settings.settings.map { it.allowMobileData }.distinctUntilChanged(),
            dataSaver
        ) { online, metered, allowMobileData, saver ->
            resolve(online, metered, allowMobileData, saver)
        }
            .stateIn(
                CoroutineScope(SupervisorJob() + Dispatchers.Default),
                SharingStarted.WhileSubscribed(5_000),
                NetworkState.READY
            )

    override suspend fun current(): NetworkState = resolve(
        online = monitor.isOnline.first(),
        metered = monitor.isMetered(),
        allowMobileData = settings.current().allowMobileData,
        saver = dataSaverEnabled()
    )

    private fun dataSaverEnabled(): Boolean =
        manager?.restrictBackgroundStatus == ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED

    private fun resolve(
        online: Boolean,
        metered: Boolean,
        allowMobileData: Boolean,
        saver: Boolean
    ): NetworkState = when {
        !online -> NetworkState.OFFLINE
        metered && !allowMobileData -> NetworkState.MOBILE_DATA_OFF
        saver -> NetworkState.DATA_SAVER
        else -> NetworkState.READY
    }
}
