package xyz.navinda.ceylonnews.ui.home

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import xyz.navinda.ceylonnews.data.model.Language
import xyz.navinda.ceylonnews.data.repository.BodyPrefetchCoordinator
import xyz.navinda.ceylonnews.data.repository.BrowserDiscovery
import xyz.navinda.ceylonnews.data.repository.FeedRefreshOperations
import xyz.navinda.ceylonnews.data.repository.FeedRepository
import xyz.navinda.ceylonnews.data.repository.RefreshReport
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

/** The stored feed position of one story, or null when it cannot be read. */
internal suspend fun positionOfArticle(
    feedRepository: FeedRepository,
    language: Language,
    sourceIds: Set<String>?,
    hideRead: Boolean,
    articleId: String
): Int? = runCatching {
    feedRepository.positionOf(
        language = language,
        sourceIds = sourceIds,
        hideRead = hideRead,
        articleId = articleId
    )
}.getOrNull()

/** Runs one Home discovery pass through the shared refresh coordinator. */
internal suspend fun discoverFeed(
    refreshCoordinator: FeedRefreshOperations,
    force: Boolean,
    browserDiscovery: BrowserDiscovery,
    sourceIds: Set<String>?,
    languageCode: String,
    onSourceFinished: ((done: Int, total: Int) -> Unit)? = null
): Result<RefreshReport> = refreshCoordinator.refresh(
    language = languageCode,
    sourceIds = sourceIds,
    foreground = true,
    force = force,
    includeBodies = false,
    browserDiscovery = browserDiscovery,
    onSourceFinished = onSourceFinished
)
