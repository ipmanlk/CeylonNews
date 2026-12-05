package xyz.navinda.ceylonnews.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.PagingData
import androidx.paging.cachedIn
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import xyz.navinda.ceylonnews.data.db.FeedItem
import xyz.navinda.ceylonnews.data.db.ResumeEntry
import xyz.navinda.ceylonnews.data.model.FeedDensity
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

/** The filter row and which pills are on. */
data class HomeUiState(
    val language: Language = Language.En,
    val sources: List<SourcePill> = emptyList(),
    val selectedIds: Set<String> = emptySet(),
    val hideRead: Boolean = false,
    val density: FeedDensity = FeedDensity.Comfortable,
    val refreshing: Boolean = false,
    val archiveLoading: Boolean = false,
    val archiveExhausted: Boolean = false,
    /** True when the reader explicitly deselected every source. */
    val noSourcesSelected: Boolean = false
)

/**
 * The home feed. It owns the current language and source filter, keeps the
 * selection stored per language, and hands paging a fresh list whenever the
 * filter changes so two filter sets never share cursors.
 */
@HiltViewModel
class HomeViewModel @Inject constructor(
    private val feedRepository: FeedRepository,
    private val sourceRepository: SourceRepository,
    private val settings: SettingsRepository,
    private val libraryRepository: LibraryRepository,
    private val refreshCoordinator: RefreshCoordinator,
    private val networkMonitor: NetworkMonitor
) : ViewModel() {
    private val language = MutableStateFlow(Language.En)

    /** null shows every source for the language; an empty set shows none. */
    private val selected = MutableStateFlow<Set<String>?>(null)
    private val refreshing = MutableStateFlow(false)
    private val archiveLoading = MutableStateFlow(false)
    private val archiveExhausted = MutableStateFlow(false)
    private var initialized = false

    /** The long-press menu, shared with search and saved. */
    val menu = CardMenuState(libraryRepository, viewModelScope)

    private val hideRead: Flow<Boolean> =
        settings.settings.map { it.hideRead }.distinctUntilChanged()

    private val density: Flow<FeedDensity> =
        settings.settings.map { it.feedDensity }.distinctUntilChanged()

    private val availableSources: Flow<List<SourcePill>> =
        combine(language, sourceRepository.observeAll()) { lang, all ->
            HomeFilters.sourcesFor(all, lang)
        }

    val state: StateFlow<HomeUiState> =
        combine(language, availableSources, selected, hideRead, density) {
                lang,
                sources,
                chosen,
                hidden,
                compact
            ->
            HomeUiState(
                language = lang,
                sources = sources,
                selectedIds = chosen ?: emptySet(),
                noSourcesSelected = chosen != null && chosen.isEmpty(),
                hideRead = hidden,
                density = compact
            )
        }
            .combine(refreshing) { current, isRefreshing ->
                current.copy(refreshing = isRefreshing)
            }
            .combine(archiveLoading) { current, loading ->
                current.copy(archiveLoading = loading)
            }
            .combine(archiveExhausted) { current, exhausted ->
                current.copy(archiveExhausted = exhausted)
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeUiState())

    /** The newest unfinished article for the resume card, separate from the
     * feed state so it never holds up the first paint. */
    val resume: StateFlow<ResumeEntry?> = libraryRepository.observeResume()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    @OptIn(ExperimentalCoroutinesApi::class)
    val feed: Flow<PagingData<FeedItem>> =
        combine(language, selected, hideRead) { lang, chosen, hidden ->
            Triple(lang, chosen, hidden)
        }
            .distinctUntilChanged()
            .flatMapLatest { (lang, chosen, hidden) ->
                feedRepository.pagingData(lang, chosen, hidden)
            }
            .cachedIn(viewModelScope)

    init {
        viewModelScope.launch {
            settings.settings.collect { stored ->
                val storedLanguage = Language.fromCode(stored.language)
                    .takeIf { it != Language.Unknown }
                    ?: Language.En
                if (!initialized || language.value != storedLanguage) {
                    initialized = true
                    language.value = storedLanguage
                    selected.value = stored.sourcesFor(storedLanguage.code)?.toSet()
                    sourceRepository.refresh()
                }
            }
        }
        viewModelScope.launch {
            availableSources.collect { sources ->
                val current = selected.value ?: return@collect
                val pruned = HomeFilters.prune(current, sources)
                if (pruned != current) {
                    selected.value = pruned
                    settings.setSelectedSourceIds(language.value.code, pruned.toList())
                }
            }
        }
    }

    /** Turns one source pill on or off and stores the choice for this language. */
    fun toggleSource(id: String) {
        val current = selected.value ?: state.value.sources.mapTo(mutableSetOf()) { it.id }
        val updated = current.toMutableSet().apply {
            if (!add(id)) remove(id)
        }
        persistSelection(updated)
    }

    /** Clears the filter so every source for the language is shown again. */
    fun clearSources() {
        persistSelection(null)
    }

    /** Opens the long-press menu for one feed row. */
    fun openMenu(item: FeedItem) {
        menu.open(item.article.toMenuArticle(item.isRead), item.article)
    }

    /** Stores the Hide-read choice so the feed keeps it across restarts. */
    fun setHideRead(hide: Boolean) {
        viewModelScope.launch {
            settings.setHideRead(hide)
        }
    }

    private fun persistSelection(ids: Set<String>?) {
        selected.value = ids
        archiveExhausted.value = false
        viewModelScope.launch {
            settings.setSelectedSourceIds(language.value.code, ids?.toList())
        }
    }

    /** Loads one older page for the current selection. */
    fun loadOlder() {
        if (archiveLoading.value) return
        viewModelScope.launch {
            archiveLoading.value = true
            try {
                if (!networkMonitor.isOnline.first()) return@launch
                if (networkMonitor.isMetered() && !settings.current().allowMobileData) {
                    return@launch
                }
                val report = refreshCoordinator.archive(
                    language = language.value.code,
                    sourceIds = selected.value,
                    reason = ArchiveReason.Depth,
                    foreground = true,
                    maxPages = 2
                ).getOrNull()
                if (report == null || report.inserted == 0) {
                    archiveExhausted.value = true
                }
            } finally {
                archiveLoading.value = false
            }
        }
    }

    /** Refreshes the active feed while the screen can host browser extraction. */
    fun refreshFeed() {
        if (refreshing.value) return
        viewModelScope.launch {
            refreshing.value = true
            try {
                if (!networkMonitor.isOnline.first()) return@launch
                sourceRepository.refresh()
                refreshCoordinator.refresh(
                    language = language.value.code,
                    sourceIds = selected.value,
                    foreground = true,
                    force = true
                )
            } finally {
                refreshing.value = false
            }
        }
    }
}
