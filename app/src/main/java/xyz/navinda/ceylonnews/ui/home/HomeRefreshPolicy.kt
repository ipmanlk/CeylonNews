package xyz.navinda.ceylonnews.ui.home

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import xyz.navinda.ceylonnews.data.repository.BodyPrefetchCoordinator
import xyz.navinda.ceylonnews.data.settings.SettingsRepository
import xyz.navinda.ceylonnews.platform.NetworkStatus

/** The network policy every Home refresh entry point shares. */
internal suspend fun canRefreshNow(
    networkMonitor: NetworkStatus,
    settings: SettingsRepository
): Boolean = networkMonitor.isOnline.first() &&
    (!networkMonitor.isMetered() || settings.current().allowMobileData)

/** Fetches the next article bodies only when the current policy allows it. */
internal fun prefetchBodies(
    scope: CoroutineScope,
    bodyPrefetch: BodyPrefetchCoordinator,
    networkMonitor: NetworkStatus,
    settings: SettingsRepository,
    languageCode: String
) {
    scope.launch {
        if (!canRefreshNow(networkMonitor, settings) || !settings.current().preloadArticles) {
            return@launch
        }
        bodyPrefetch.prefetch(languageCode)
    }
}
