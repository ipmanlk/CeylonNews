package xyz.navinda.ceylonnews.ui.settings

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import xyz.navinda.ceylonnews.data.model.ArticleFontSize
import xyz.navinda.ceylonnews.data.model.FeedDensity
import xyz.navinda.ceylonnews.data.model.ImageLoading
import xyz.navinda.ceylonnews.data.model.ThemeChoice
import xyz.navinda.ceylonnews.data.model.VideoLoading
import xyz.navinda.ceylonnews.data.settings.DEFAULT_REFRESH_INTERVAL_MINUTES
import xyz.navinda.ceylonnews.data.settings.SettingsRepository
import xyz.navinda.ceylonnews.data.store.CacheUsage
import xyz.navinda.ceylonnews.data.store.StoreCacheClear
import xyz.navinda.ceylonnews.data.store.StoreReset
import xyz.navinda.ceylonnews.data.store.StoreUsage
import xyz.navinda.ceylonnews.data.time.Clock
import xyz.navinda.ceylonnews.platform.notifications.NewStoryAlertNotifier
import xyz.navinda.ceylonnews.platform.work.BackgroundWorkScheduler

/** The cache size row: still counting, a number, or not measurable. */
sealed interface CacheSizeState {
    data object Loading : CacheSizeState
    data class Value(val usage: CacheUsage) : CacheSizeState
    data object Unavailable : CacheSizeState
}

/** Everything the Settings screen shows. */
data class SettingsUiState(
    val theme: ThemeChoice = ThemeChoice.System,
    val language: String = "en",
    val customFont: Boolean = false,
    val fontSize: ArticleFontSize = ArticleFontSize.Medium,
    val density: FeedDensity = FeedDensity.Comfortable,
    val hideRead: Boolean = false,
    val cache: CacheSizeState = CacheSizeState.Loading,
    val refreshIntervalMinutes: Int = DEFAULT_REFRESH_INTERVAL_MINUTES,
    val allowMobileData: Boolean = true,
    val imageLoading: ImageLoading = ImageLoading.Always,
    val videoLoading: VideoLoading = VideoLoading.WithArticle,
    val preloadArticles: Boolean = true,
    val newStoryAlerts: Boolean = false,
    val alertIntervalMinutes: Int = 60
)

/** Settings. Every change persists immediately; the cache size is measured here. */
@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settings: SettingsRepository,
    private val storeUsage: StoreUsage,
    private val cacheClear: StoreCacheClear,
    private val storeReset: StoreReset,
    private val newStoryNotifier: NewStoryAlertNotifier,
    private val clock: Clock,
    private val appScope: CoroutineScope,
    @ApplicationContext private val context: Context
) : ViewModel() {
    private val cache = MutableStateFlow<CacheSizeState>(CacheSizeState.Loading)

    val state: StateFlow<SettingsUiState> = combine(settings.settings, cache) { stored, size ->
        SettingsUiState(
            theme = stored.theme,
            language = stored.language ?: "en",
            customFont = stored.customFont,
            fontSize = stored.articleFontSize,
            density = stored.feedDensity,
            hideRead = stored.hideRead,
            cache = size,
            refreshIntervalMinutes = stored.refreshIntervalMinutes,
            allowMobileData = stored.allowMobileData,
            imageLoading = stored.imageLoading,
            videoLoading = stored.videoLoading,
            preloadArticles = stored.preloadArticles,
            newStoryAlerts = stored.newStoryAlerts,
            alertIntervalMinutes = stored.alertIntervalMinutes
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SettingsUiState())

    init {
        refreshCacheSize()
    }

    fun setTheme(theme: ThemeChoice) {
        viewModelScope.launch {
            settings.setTheme(theme)
        }
    }

    fun setLanguage(code: String) {
        viewModelScope.launch {
            settings.setLanguage(code)
            BackgroundWorkScheduler.enqueueRefreshNow(context)
        }
    }

    fun setCustomFont(enabled: Boolean) {
        viewModelScope.launch { settings.setCustomFont(enabled) }
    }

    fun setArticleFontSize(size: ArticleFontSize) {
        viewModelScope.launch { settings.setArticleFontSize(size) }
    }

    /** Stores the feed density. The feed rebuilds its cards live. */
    fun setFeedDensity(density: FeedDensity) {
        viewModelScope.launch { settings.setFeedDensity(density) }
    }

    fun setHideRead(hide: Boolean) {
        viewModelScope.launch { settings.setHideRead(hide) }
    }

    fun setRefreshInterval(minutes: Int) {
        viewModelScope.launch {
            settings.setRefreshIntervalMinutes(minutes)
            BackgroundWorkScheduler.scheduleRefresh(context, settings.current(), update = true)
        }
    }

    fun setAllowMobileData(allow: Boolean) {
        viewModelScope.launch {
            settings.setAllowMobileData(allow)
            BackgroundWorkScheduler.scheduleRefresh(context, settings.current(), update = true)
        }
    }

    fun setImageLoading(mode: ImageLoading) {
        viewModelScope.launch { settings.setImageLoading(mode) }
    }

    fun setVideoLoading(mode: VideoLoading) {
        viewModelScope.launch { settings.setVideoLoading(mode) }
    }

    fun setPreloadArticles(enabled: Boolean) {
        viewModelScope.launch { settings.setPreloadArticles(enabled) }
    }

    fun setAlertInterval(minutes: Int) {
        viewModelScope.launch { settings.setAlertIntervalMinutes(minutes) }
    }

    /** Called only after the notification permission is granted (or not needed). */
    fun enableNewStoryAlerts() {
        viewModelScope.launch {
            newStoryNotifier.ensureChannel()
            settings.setNewStoryAlerts(true, clock.nowMillis())
            // Stories that arrived while alerts were off are already old news; claim
            // them so turning alerts on does not announce a heap of them at once.
            settings.current().language?.let { language ->
                newStoryNotifier.claimPending(language)
            }
        }
    }

    fun disableNewStoryAlerts() {
        viewModelScope.launch {
            settings.setNewStoryAlerts(false, clock.nowMillis())
            newStoryNotifier.cancel()
        }
    }

    fun refreshCacheSize() {
        viewModelScope.launch {
            cache.value = runCatching { storeUsage.read() }
                .fold({ CacheSizeState.Value(it) }, { CacheSizeState.Unavailable })
        }
    }

    /** Clears the caches, reports whether it worked and measures the result again. */
    fun clearCache(onResult: (Boolean) -> Unit) {
        viewModelScope.launch {
            val cleared = runCatching { cacheClear.run() }.isSuccess
            cache.value = runCatching { storeUsage.read() }
                .fold({ CacheSizeState.Value(it) }, { CacheSizeState.Unavailable })
            onResult(cleared)
        }
    }

    /**
     * Removes everything and returns to the language choice. It runs outside this screen,
     * which the reset itself replaces, so it always finishes.
     */
    fun reset() {
        appScope.launch {
            newStoryNotifier.cancel()
            storeReset.run()
        }
    }
}
