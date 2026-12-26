package xyz.navinda.ceylonnews.ui.settings

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.WorkManager
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Instant
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import xyz.navinda.ceylonnews.BuildConfig
import xyz.navinda.ceylonnews.data.model.ArticleFontSize
import xyz.navinda.ceylonnews.data.model.FeedDensity
import xyz.navinda.ceylonnews.data.model.ImageLoading
import xyz.navinda.ceylonnews.data.model.Language
import xyz.navinda.ceylonnews.data.model.ThemeChoice
import xyz.navinda.ceylonnews.data.model.VideoLoading
import xyz.navinda.ceylonnews.data.repository.AppResetRepository
import xyz.navinda.ceylonnews.data.repository.CacheRepository
import xyz.navinda.ceylonnews.data.repository.CacheUsage
import xyz.navinda.ceylonnews.data.repository.DiagnosticsRepository
import xyz.navinda.ceylonnews.data.repository.SourceRepository
import xyz.navinda.ceylonnews.data.settings.DEFAULT_REFRESH_INTERVAL_MINUTES
import xyz.navinda.ceylonnews.data.settings.SettingsRepository
import xyz.navinda.ceylonnews.data.source.SourceCatalogEndpoint
import xyz.navinda.ceylonnews.data.time.Clock
import xyz.navinda.ceylonnews.platform.browser.BrowserRenderSession
import xyz.navinda.ceylonnews.platform.browser.clearBrowserStorage
import xyz.navinda.ceylonnews.platform.notifications.NewStoryAlertNotifier
import xyz.navinda.ceylonnews.platform.work.RefreshWorkScheduler
import xyz.navinda.ceylonnews.ui.common.HomeFilters
import xyz.navinda.ceylonnews.ui.common.SourcePill
import xyz.navinda.ceylonnews.widget.HeadlinesWidget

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
    val sourceCount: Int = 0,
    val sourceUpdatesEnabled: Boolean = false,
    val availableSources: List<SourcePill> = emptyList(),
    val selectedSourceIds: Set<String>? = null
)

/** Settings. Every change persists immediately; the cache size is measured here. */
@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settings: SettingsRepository,
    private val cacheRepository: CacheRepository,
    private val resetRepository: AppResetRepository,
    private val sourceRepository: SourceRepository,
    private val diagnosticsRepository: DiagnosticsRepository,
    private val browserRenderSession: BrowserRenderSession,
    private val newStoryNotifier: NewStoryAlertNotifier,
    private val clock: Clock,
    @ApplicationContext private val context: Context
) : ViewModel() {
    private val cache = MutableStateFlow<CacheSizeState>(CacheSizeState.Loading)

    val state: StateFlow<SettingsUiState> = combine(
        settings.settings,
        cache,
        sourceRepository.observeAll(),
        sourceRepository.observeCatalogStatus()
    ) { stored, size, allSources, catalog ->
        val language = Language.fromCode(stored.language ?: "en")
            .takeIf { it != Language.Unknown }
            ?: Language.En
        val availableSources = HomeFilters.sourcesFor(allSources, language)
        val selectedSourceIds = HomeFilters.normalize(
            stored.sourcesFor(language.code)?.toSet()
        )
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
            sourceCount = catalog?.sourceCount ?: 0,
            sourceUpdatesEnabled = SourceCatalogEndpoint.enabled,
            availableSources = availableSources,
            selectedSourceIds = selectedSourceIds
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SettingsUiState())

    init {
        refreshCacheSize()
        viewModelScope.launch {
            sourceRepository.refresh()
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
            RefreshWorkScheduler.enqueueImmediate(context)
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
            val current = settings.current()
            RefreshWorkScheduler.schedulePeriodic(
                context,
                current.refreshIntervalMinutes,
                current.allowMobileData,
                update = true
            )
        }
    }

    fun setAllowMobileData(allow: Boolean) {
        viewModelScope.launch {
            settings.setAllowMobileData(allow)
            val current = settings.current()
            RefreshWorkScheduler.schedulePeriodic(
                context,
                current.refreshIntervalMinutes,
                current.allowMobileData,
                update = true
            )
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

    fun checkSourceUpdates(onResult: (Boolean, Boolean) -> Unit) {
        viewModelScope.launch {
            val result = sourceRepository.checkForUpdates(force = true)
            onResult(result.isSuccess, result.getOrDefault(false))
        }
    }

    /** Stores the sources shown in the feed for the current language. */
    fun setSourceSelection(sourceIds: Set<String>?) {
        viewModelScope.launch {
            val available = state.value.availableSources
            val normalized = sourceIds?.let {
                HomeFilters.normalize(HomeFilters.prune(it, available))
            }
            settings.setSelectedSourceIds(state.value.language, normalized?.toList())
        }
    }

    fun resetSourceList(onResult: (Boolean) -> Unit) {
        viewModelScope.launch {
            onResult(sourceRepository.resetToBundled().isSuccess)
        }
    }

    fun shareDiagnostics(onResult: (String?) -> Unit) {
        viewModelScope.launch {
            val report = runCatching {
                val bundle = sourceRepository.bundle()
                val diagnostics = diagnosticsRepository.snapshot(clock.nowMillis())
                DiagnosticsReport.format(
                    appVersion = BuildConfig.APP_VERSION,
                    generatedAtUtc = Instant.ofEpochMilli(clock.nowMillis()).toString(),
                    bundleVersion = bundle.bundleVersion,
                    sourceCount = bundle.sources.size,
                    pipelineCount = bundle.sources.sumOf { it.languages.size },
                    sourceStates = diagnostics.sourceStates,
                    extractionOutcomes = diagnostics.extractionOutcomes,
                    timestamps = diagnostics.timestamps,
                    rejectedReasons = diagnostics.rejectedReasons,
                    resources = browserRenderSession.diagnosticsSnapshot()
                )
            }.getOrNull()
            onResult(report)
        }
    }

    fun refreshCacheSize() {
        viewModelScope.launch {
            cache.value = runCatching { cacheRepository.usage() }
                .fold({ CacheSizeState.Value(it) }, { CacheSizeState.Unavailable })
        }
    }

    /** Clears the caches, reports whether it worked and measures the result again. */
    fun clearCache(onResult: (Boolean) -> Unit) {
        viewModelScope.launch {
            val cleared = runCatching { cacheRepository.clear() }.isSuccess
            cache.value = runCatching { cacheRepository.usage() }
                .fold({ CacheSizeState.Value(it) }, { CacheSizeState.Unavailable })
            onResult(cleared)
        }
    }

    fun reset() {
        viewModelScope.launch {
            resetRepository.reset()
            clearBrowserStorage()
            newStoryNotifier.cancel()
            HeadlinesWidget.refresh(context)
            WorkManager.getInstance(context).cancelAllWork()
        }
    }
}
