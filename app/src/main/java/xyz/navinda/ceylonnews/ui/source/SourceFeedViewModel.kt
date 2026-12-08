package xyz.navinda.ceylonnews.ui.source

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.PagingData
import androidx.paging.cachedIn
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import xyz.navinda.ceylonnews.data.model.FeedItem
import xyz.navinda.ceylonnews.data.model.Language
import xyz.navinda.ceylonnews.data.repository.ArchiveReason
import xyz.navinda.ceylonnews.data.repository.CardMenuState
import xyz.navinda.ceylonnews.data.repository.FeedRepository
import xyz.navinda.ceylonnews.data.repository.LibraryRepository
import xyz.navinda.ceylonnews.data.repository.RefreshCoordinator
import xyz.navinda.ceylonnews.data.repository.SourceRepository
import xyz.navinda.ceylonnews.data.repository.toMenuArticle
import xyz.navinda.ceylonnews.data.settings.SettingsRepository
import xyz.navinda.ceylonnews.platform.NetworkMonitor

/**
 * One source's articles. It reuses the home feed's pager with a single source
 * id, following the stored language, so no API change is needed.
 */
@HiltViewModel
class SourceFeedViewModel @Inject constructor(
    private val feedRepository: FeedRepository,
    private val sourceRepository: SourceRepository,
    private val settings: SettingsRepository,
    private val refreshCoordinator: RefreshCoordinator,
    private val networkMonitor: NetworkMonitor,
    libraryRepository: LibraryRepository
) : ViewModel() {
    private val sourceId = MutableStateFlow("")
    private val language = MutableStateFlow(Language.En)
    private val refreshing = MutableStateFlow(false)
    val archiveLoading = MutableStateFlow(false)
    val archiveExhausted = MutableStateFlow(false)
    val isRefreshing = refreshing.asStateFlow()

    /** The long-press menu, shared with the feed and search. */
    val menu = CardMenuState(libraryRepository, viewModelScope)

    @OptIn(ExperimentalCoroutinesApi::class)
    val feed: Flow<PagingData<FeedItem>> =
        combine(language, sourceId) { lang, id -> lang to id }
            .distinctUntilChanged()
            .flatMapLatest { (lang, id) ->
                if (id.isBlank()) {
                    flowOf(PagingData.empty())
                } else {
                    feedRepository.pagingData(lang, setOf(id), hideRead = false)
                }
            }
            .cachedIn(viewModelScope)

    init {
        viewModelScope.launch {
            settings.settings.collect { stored ->
                val storedLanguage = Language.fromCode(stored.language)
                    .takeIf { it != Language.Unknown }
                    ?: Language.En
                if (language.value != storedLanguage) {
                    language.value = storedLanguage
                    archiveExhausted.value = false
                    sourceRepository.refresh()
                }
            }
        }
    }

    /** Points the pager at one source. */
    fun openSource(id: String) {
        if (sourceId.value != id) archiveExhausted.value = false
        sourceId.value = id
    }

    /** The feed position of a story after rows were inserted around it. */
    suspend fun positionOf(articleId: String): Int? = runCatching {
        feedRepository.positionOf(
            language = language.value,
            sourceIds = setOf(sourceId.value),
            hideRead = false,
            articleId = articleId
        )
    }.getOrNull()

    /** Loads one older page for this source. */
    fun loadOlder() {
        val id = sourceId.value
        if (id.isBlank() || archiveLoading.value) return
        viewModelScope.launch {
            archiveLoading.value = true
            try {
                if (!networkMonitor.isOnline.first()) return@launch
                if (networkMonitor.isMetered() && !settings.current().allowMobileData) {
                    return@launch
                }
                val report = refreshCoordinator.archive(
                    language = language.value.code,
                    sourceIds = setOf(id),
                    reason = ArchiveReason.Depth,
                    foreground = true,
                    maxPages = 2
                ).getOrNull() ?: return@launch
                archiveExhausted.value = report.exhausted
            } finally {
                archiveLoading.value = false
            }
        }
    }

    /** Refreshes this source while the screen can host browser extraction. */
    fun refreshSource() {
        val id = sourceId.value
        if (id.isBlank() || refreshing.value) return
        refreshing.value = true
        viewModelScope.launch {
            try {
                if (!networkMonitor.isOnline.first()) return@launch
                sourceRepository.refresh()
                refreshCoordinator.refresh(
                    language = language.value.code,
                    sourceIds = setOf(id),
                    foreground = true,
                    force = true,
                    includeBodies = false
                )
            } finally {
                refreshing.value = false
            }
        }
    }

    /** Opens the long-press menu for one row. */
    fun openMenu(item: FeedItem) {
        menu.open(item.article.toMenuArticle(item.isRead), item.article)
    }
}
