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
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import xyz.navinda.ceylonnews.data.health.EnabledPipelines
import xyz.navinda.ceylonnews.data.health.SourceHealthRepository
import xyz.navinda.ceylonnews.data.health.SourceOutage
import xyz.navinda.ceylonnews.data.model.ArticleFontSize
import xyz.navinda.ceylonnews.data.model.CacheUsage
import xyz.navinda.ceylonnews.data.model.FeedDensity
import xyz.navinda.ceylonnews.data.model.ImageLoading
import xyz.navinda.ceylonnews.data.model.ThemeChoice
import xyz.navinda.ceylonnews.data.model.VideoLoading
import xyz.navinda.ceylonnews.data.settings.DEFAULT_REFRESH_INTERVAL_MINUTES
import xyz.navinda.ceylonnews.data.settings.SettingsRepository
import xyz.navinda.ceylonnews.data.settings.SourceChoice
import xyz.navinda.ceylonnews.data.settings.SourceSettingsCatalog
import xyz.navinda.ceylonnews.data.settings.StorageSettings
import xyz.navinda.ceylonnews.platform.NetworkStatus
import xyz.navinda.ceylonnews.platform.notifications.NewStoryAlertNotifier
import xyz.navinda.ceylonnews.platform.work.BackgroundWorkScheduler
import xyz.navinda.ceylonnews.ui.common.SourcePill
import xyz.navinda.ceylonnews.ui.common.SourceSelectionRules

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
    val alertIntervalMinutes: Int = 60,
    val availableSources: List<SourcePill> = emptyList(),
    val sourceChoice: SourceChoice = SourceChoice.Recommended,
    val recommendedIds: Set<String> = emptySet(),
    val outages: Map<String, SourceOutage> = emptyMap()
)

/** Settings. Every change persists immediately; the cache size is measured here. */
@HiltViewModel
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class SettingsViewModel @Inject constructor(
    private val settings: SettingsRepository,
    private val storage: StorageSettings,
    private val newStoryNotifier: NewStoryAlertNotifier,
    private val catalog: SourceSettingsCatalog,
    private val appScope: CoroutineScope,
    @ApplicationContext private val context: Context,
    sourceHealth: SourceHealthRepository,
    network: NetworkStatus
) : ViewModel() {
    private val cache = MutableStateFlow<CacheSizeState>(CacheSizeState.Loading)
    private val outages = settings.settings
        .map { EnabledPipelines.language(it) }
        .distinctUntilChanged()
        .flatMapLatest { language ->
            network.isOnline.flatMapLatest { online ->
                if (online) sourceHealth.outages(language) else flowOf(emptyMap())
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    val state: StateFlow<SettingsUiState> = combine(
        settings.settings,
        cache,
        catalog.state,
        outages
    ) { stored, size, active, sourceOutages ->
        val catalogState = active ?: guardedSettingsCall { catalog.load() }
        val language = EnabledPipelines.language(stored)
        val available = catalogState?.sourcesIn(language).orEmpty()
            .map { SourcePill(it.id, it.name) }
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
            alertIntervalMinutes = stored.alertIntervalMinutes,
            availableSources = available,
            sourceChoice = sourceChoiceFor(
                stored.choiceFor(language),
                available,
                catalogState?.recommended?.idsFor(language).orEmpty()
            ),
            outages = sourceOutages,
            recommendedIds = catalogState?.recommended?.idsFor(language).orEmpty()
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SettingsUiState())

    private fun sourceChoiceFor(
        choice: SourceChoice,
        available: List<SourcePill>,
        recommended: Set<String>
    ): SourceChoice = when (choice) {
        SourceChoice.All -> choice

        SourceChoice.Recommended -> if (recommended.isEmpty()) SourceChoice.All else choice

        is SourceChoice.Only -> SourceSelectionRules.choiceFor(
            SourceSelectionRules.checkedIds(choice, available, recommended),
            available,
            recommended
        ) ?: SourceChoice.Recommended
    }

    init {
        refreshCacheSize()
    }

    /** Stores the source choice for the current language. */
    fun setSourceChoice(choice: SourceChoice) {
        viewModelScope.launch {
            val language = EnabledPipelines.language(settings.current())
            settings.setSourceChoice(language, choice)
        }
    }

    fun setTheme(theme: ThemeChoice) {
        viewModelScope.launch {
            settings.setTheme(theme)
        }
    }

    fun setLanguage(code: String) {
        viewModelScope.launch {
            settings.setLanguage(code)
            BackgroundWorkScheduler.enqueueRefreshNow(
                context,
                allowMobileData = settings.current().allowMobileData
            )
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
            settings.setNewStoryAlerts(true)
            // Stories that arrived while alerts were off are already old news; claim
            // them so turning alerts on does not announce a heap of them at once.
            settings.current().language?.let { language ->
                newStoryNotifier.claimPending(language)
            }
        }
    }

    fun disableNewStoryAlerts() {
        viewModelScope.launch {
            settings.setNewStoryAlerts(false)
            newStoryNotifier.cancel()
        }
    }

    fun refreshCacheSize() {
        viewModelScope.launch {
            cache.value = runCatching { storage.usage() }
                .fold({ CacheSizeState.Value(it) }, { CacheSizeState.Unavailable })
        }
    }

    /** Clears the caches, reports whether it worked and measures the result again. */
    fun clearCache(onResult: (Boolean) -> Unit) {
        viewModelScope.launch {
            val cleared = runCatching { storage.clearCache() }.isSuccess
            cache.value = runCatching { storage.usage() }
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
            storage.reset()
        }
    }
}
