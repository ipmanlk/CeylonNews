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
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import xyz.navinda.ceylonnews.data.model.FeedDensity
import xyz.navinda.ceylonnews.data.model.FeedItem
import xyz.navinda.ceylonnews.data.model.Language
import xyz.navinda.ceylonnews.data.model.ResumeEntry
import xyz.navinda.ceylonnews.data.repository.ArchiveReason
import xyz.navinda.ceylonnews.data.repository.BodyPrefetchCoordinator
import xyz.navinda.ceylonnews.data.repository.BrowserDiscovery
import xyz.navinda.ceylonnews.data.repository.CardMenuState
import xyz.navinda.ceylonnews.data.repository.FeedRepository
import xyz.navinda.ceylonnews.data.repository.LibraryRepository
import xyz.navinda.ceylonnews.data.repository.RefreshCoordinator
import xyz.navinda.ceylonnews.data.repository.RefreshReport
import xyz.navinda.ceylonnews.data.repository.SourceRepository
import xyz.navinda.ceylonnews.data.repository.toMenuArticle
import xyz.navinda.ceylonnews.data.settings.SettingsRepository
import xyz.navinda.ceylonnews.platform.NetworkMonitor
import xyz.navinda.ceylonnews.ui.common.HomeFilters
import xyz.navinda.ceylonnews.ui.common.SourcePill

/** The filter row and which pills are on. */
data class HomeUiState(
    val language: Language = Language.En,
    val sources: List<SourcePill> = emptyList(),
    val selectedIds: Set<String> = emptySet(),
    val hideRead: Boolean = false,
    val density: FeedDensity = FeedDensity.Comfortable,
    val refreshing: Boolean = false,
    val refreshProgress: Float = 0f,
    val syncing: Boolean = false,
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
    private val bodyPrefetch: BodyPrefetchCoordinator,
    private val networkMonitor: NetworkMonitor
) : ViewModel() {
    private val language = MutableStateFlow(Language.En)

    /** null shows every source for the language; an empty set shows none. */
    private val selected = MutableStateFlow<Set<String>?>(null)
    private val refreshing = MutableStateFlow(false)
    private val refreshProgress = MutableStateFlow(0f)
    private val syncing = MutableStateFlow(false)
    private val archiveLoading = MutableStateFlow(false)
    private val archiveExhausted = MutableStateFlow(false)
    private var initialized = false
    private var startupRefreshStarted = false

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
            .combine(refreshProgress) { current, progress ->
                current.copy(refreshProgress = progress)
            }
            .combine(syncing) { current, isSyncing ->
                current.copy(syncing = isSyncing)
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
                    archiveExhausted.value = false
                    sourceRepository.refresh()
                }
                if (!startupRefreshStarted) {
                    startupRefreshStarted = true
                    refreshOnOpen()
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
        persistSelection(HomeFilters.toggle(selected.value, state.value.sources, id))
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

    /** The feed position of a story after rows were inserted around it. */
    suspend fun positionOf(articleId: String): Int? = runCatching {
        feedRepository.positionOf(
            language = language.value,
            sourceIds = selected.value,
            hideRead = settings.current().hideRead,
            articleId = articleId
        )
    }.getOrNull()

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
                val archivedLanguage = language.value.code
                val report = refreshCoordinator.archive(
                    language = archivedLanguage,
                    sourceIds = selected.value,
                    reason = ArchiveReason.Depth,
                    foreground = true,
                    maxPages = 2
                ).getOrNull() ?: return@launch
                if (language.value.code == archivedLanguage) {
                    archiveExhausted.value = report.exhausted
                }
            } finally {
                archiveLoading.value = false
            }
        }
    }

    /**
     * Refreshes the active feed while the screen can host browser discovery.
     * Plain feeds finish first and close the pull indicator; browser-backed
     * sources and article bodies continue afterwards without holding the UI.
     */
    fun refreshFeed() {
        if (refreshing.value) return
        viewModelScope.launch {
            refreshing.value = true
            refreshProgress.value = 0f
            var discovered = false
            var fastSources = 0
            try {
                if (!networkAllowsRefresh()) return@launch
                sourceRepository.refresh()
                val fast = discover(
                    force = true,
                    browserDiscovery = BrowserDiscovery.Exclude,
                    onSourceFinished = { done, total ->
                        if (total > 0) {
                            val fraction = done.toFloat() / total
                            refreshProgress.update { current -> maxOf(current, fraction) }
                        }
                    }
                )
                discovered = fast.isSuccess
                fastSources = fast.getOrNull()?.sourcesVisited ?: 0
                if (discovered && fastSources == 0) {
                    discover(force = true, browserDiscovery = BrowserDiscovery.Only)
                }
            } finally {
                refreshing.value = false
                refreshProgress.value = 0f
            }
            if (!discovered) return@launch
            prefetchBodies()
            if (fastSources > 0) {
                viewModelScope.launch {
                    discover(force = true, browserDiscovery = BrowserDiscovery.Only)
                }
            }
        }
    }

    /** Refreshes due sources quietly after the feed has painted. */
    private fun refreshOnOpen() {
        viewModelScope.launch {
            if (refreshing.value || !networkAllowsRefresh()) return@launch
            syncing.value = true
            var discovered = false
            var fastSources = 0
            try {
                sourceRepository.refresh()
                val fast = discover(force = false, browserDiscovery = BrowserDiscovery.Exclude)
                discovered = fast.isSuccess
                fastSources = fast.getOrNull()?.sourcesVisited ?: 0
                if (discovered && fastSources == 0) {
                    discover(force = false, browserDiscovery = BrowserDiscovery.Only)
                }
                if (discovered && fastSources > 0) {
                    discover(force = false, browserDiscovery = BrowserDiscovery.Only)
                }
            } finally {
                syncing.value = false
            }
        }
    }

    private suspend fun discover(
        force: Boolean,
        browserDiscovery: BrowserDiscovery,
        onSourceFinished: ((done: Int, total: Int) -> Unit)? = null
    ): Result<RefreshReport> = refreshCoordinator.refresh(
        language = language.value.code,
        sourceIds = selected.value,
        foreground = true,
        force = force,
        includeBodies = false,
        browserDiscovery = browserDiscovery,
        onSourceFinished = onSourceFinished
    )

    private fun prefetchBodies() {
        viewModelScope.launch {
            if (!networkAllowsRefresh() || !settings.current().preloadArticles) return@launch
            bodyPrefetch.prefetch(language.value.code)
        }
    }

    private suspend fun networkAllowsRefresh(): Boolean =
        networkMonitor.isOnline.first() &&
            (!networkMonitor.isMetered() || settings.current().allowMobileData)
}
