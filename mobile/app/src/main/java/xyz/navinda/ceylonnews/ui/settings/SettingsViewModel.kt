package xyz.navinda.ceylonnews.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import xyz.navinda.ceylonnews.data.model.ArticleFontSize
import xyz.navinda.ceylonnews.data.model.FeedDensity
import xyz.navinda.ceylonnews.data.model.ThemeChoice
import xyz.navinda.ceylonnews.data.repository.AppResetRepository
import xyz.navinda.ceylonnews.data.repository.CacheRepository
import xyz.navinda.ceylonnews.data.settings.SettingsRepository

/** The cache size row: still counting, a number, or not measurable. */
sealed interface CacheSizeState {
    data object Loading : CacheSizeState
    data class Value(val bytes: Long) : CacheSizeState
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
    val cache: CacheSizeState = CacheSizeState.Loading
)

/** Settings. Every change persists immediately; the cache size is measured here. */
@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settings: SettingsRepository,
    private val cacheRepository: CacheRepository,
    private val resetRepository: AppResetRepository
) : ViewModel() {
    private val cache = MutableStateFlow<CacheSizeState>(CacheSizeState.Loading)

    val state: StateFlow<SettingsUiState> = combine(settings.settings, cache) { stored, size ->
        SettingsUiState(
            theme = stored.theme,
            language = stored.language ?: "en",
            customFont = stored.customFont != false,
            fontSize = stored.articleFontSize,
            density = stored.feedDensity,
            hideRead = stored.hideRead,
            cache = size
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
        viewModelScope.launch { settings.setLanguage(code) }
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

    fun refreshCacheSize() {
        viewModelScope.launch {
            cache.value = runCatching { cacheRepository.sizeBytes() }
                .fold({ CacheSizeState.Value(it) }, { CacheSizeState.Unavailable })
        }
    }

    /** Clears the caches, reports whether it worked and measures the result again. */
    fun clearCache(onResult: (Boolean) -> Unit) {
        viewModelScope.launch {
            val cleared = runCatching { cacheRepository.clear() }.isSuccess
            cache.value = runCatching { cacheRepository.sizeBytes() }
                .fold({ CacheSizeState.Value(it) }, { CacheSizeState.Unavailable })
            onResult(cleared)
        }
    }

    fun reset() {
        viewModelScope.launch { resetRepository.reset() }
    }
}
