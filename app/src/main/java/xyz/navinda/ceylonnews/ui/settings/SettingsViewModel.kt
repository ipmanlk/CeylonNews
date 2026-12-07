package xyz.navinda.ceylonnews.ui.settings

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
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
import xyz.navinda.ceylonnews.data.model.ThemeChoice
import xyz.navinda.ceylonnews.data.repository.AppResetRepository
import xyz.navinda.ceylonnews.data.repository.ArchiveReason
import xyz.navinda.ceylonnews.data.repository.CacheRepository
import xyz.navinda.ceylonnews.data.repository.CacheUsage
import xyz.navinda.ceylonnews.data.repository.DiagnosticsRepository
import xyz.navinda.ceylonnews.data.repository.RefreshCoordinator
import xyz.navinda.ceylonnews.data.repository.SourceRepository
import xyz.navinda.ceylonnews.data.settings.SettingsRepository
import xyz.navinda.ceylonnews.ingest.config.ArchiveType
import xyz.navinda.ceylonnews.platform.browser.BrowserRenderSession
import xyz.navinda.ceylonnews.platform.work.RefreshWorkScheduler

/** The cache size row: still counting, a number, or not measurable. */
sealed interface CacheSizeState {
    data object Loading : CacheSizeState
    data class Value(val usage: CacheUsage) : CacheSizeState
    data object Unavailable : CacheSizeState
}

/** One publisher offered by the manual archive action. */
data class ArchiveSourceOption(val id: String, val name: String, val canArchive: Boolean)

/** Everything the Settings screen shows. */
data class SettingsUiState(
    val theme: ThemeChoice = ThemeChoice.System,
    val language: String = "en",
    val customFont: Boolean = false,
    val fontSize: ArticleFontSize = ArticleFontSize.Medium,
    val density: FeedDensity = FeedDensity.Comfortable,
    val hideRead: Boolean = false,
    val cache: CacheSizeState = CacheSizeState.Loading,
    val refreshIntervalMinutes: Int = 60,
    val allowMobileData: Boolean = true,
    val archiveAutoFill: Boolean = false,
    val sourceCount: Int = 0,
    val sourceBundleVersion: Long = 1,
    val archiveSources: List<ArchiveSourceOption> = emptyList()
)

/** Settings. Every change persists immediately; the cache size is measured here. */
@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settings: SettingsRepository,
    private val cacheRepository: CacheRepository,
    private val resetRepository: AppResetRepository,
    private val sourceRepository: SourceRepository,
    private val refreshCoordinator: RefreshCoordinator,
    private val diagnosticsRepository: DiagnosticsRepository,
    private val browserRenderSession: BrowserRenderSession,
    @ApplicationContext private val context: Context
) : ViewModel() {
    private val cache = MutableStateFlow<CacheSizeState>(CacheSizeState.Loading)
    private val archiveSources = MutableStateFlow<List<ArchiveSourceOption>>(emptyList())

    val state: StateFlow<SettingsUiState> = combine(
        settings.settings,
        cache,
        sourceRepository.observeCatalogStatus(),
        archiveSources
    ) { stored, size, catalog, sources ->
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
            archiveAutoFill = stored.archiveAutoFill,
            sourceCount = catalog?.sourceCount ?: 0,
            sourceBundleVersion = catalog?.version ?: 1,
            archiveSources = sources
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SettingsUiState())

    init {
        refreshCacheSize()
        viewModelScope.launch {
            sourceRepository.refresh()
            archiveSources.value = sourceRepository.bundle().sources.map { source ->
                ArchiveSourceOption(
                    id = source.id,
                    name = source.name,
                    canArchive = source.languages.any { it.archive.type != ArchiveType.None }
                )
            }
        }
    }

    /** Walks one older page for the chosen publisher in the foreground. */
    fun fetchOlder(sourceId: String) {
        viewModelScope.launch {
            val language = settings.current().language ?: return@launch
            refreshCoordinator.archive(
                language = language,
                sourceIds = setOf(sourceId),
                reason = ArchiveReason.Manual,
                foreground = true,
                maxPages = 2
            )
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

    fun setArchiveAutoFill(enabled: Boolean) {
        viewModelScope.launch {
            settings.setArchiveAutoFill(enabled)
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

    fun checkSourceUpdates(onResult: (Boolean, Boolean) -> Unit) {
        viewModelScope.launch {
            val result = sourceRepository.checkForUpdates(force = true)
            onResult(result.isSuccess, result.getOrDefault(false))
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
                val diagnostics = diagnosticsRepository.snapshot(System.currentTimeMillis())
                DiagnosticsReport.format(
                    appVersion = BuildConfig.APP_VERSION,
                    generatedAtUtc = Instant.now().toString(),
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
        viewModelScope.launch { resetRepository.reset() }
    }
}
