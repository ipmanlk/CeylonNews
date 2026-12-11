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
import xyz.navinda.ceylonnews.data.repository.FeedRefreshOperations
import xyz.navinda.ceylonnews.data.repository.FeedRepository
import xyz.navinda.ceylonnews.data.repository.LibraryRepository
import xyz.navinda.ceylonnews.data.repository.RefreshReport
import xyz.navinda.ceylonnews.data.repository.SourceRepository
import xyz.navinda.ceylonnews.data.repository.toMenuArticle
import xyz.navinda.ceylonnews.data.settings.SettingsRepository
import xyz.navinda.ceylonnews.platform.NetworkStatus
import xyz.navinda.ceylonnews.ui.common.HomeFilters
import xyz.navinda.ceylonnews.ui.common.SourcePill

/** Owns the home feed language, source filter and paging. */
@HiltViewModel
class HomeViewModel @Inject constructor(
    private val feedRepository: FeedRepository,
    private val sourceRepository: SourceRepository,
    private val settings: SettingsRepository,
    private val libraryRepository: LibraryRepository,
    private val refreshCoordinator: FeedRefreshOperations,
    private val bodyPrefetch: BodyPrefetchCoordinator,
    private val networkMonitor: NetworkStatus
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
    private var refreshQueued = false
    private var queuedRefreshSources: Set<String>? = null
    private var queuedRefreshLanguage: String? = null
    private var queuedBodyPrefetch = false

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
                    val languageChanged = initialized
                    initialized = true
                    language.value = storedLanguage
                    selected.value = HomeFilters.normalize(
                        stored.sourcesFor(storedLanguage.code)?.toSet()
                    )
                    archiveExhausted.value = false
                    sourceRepository.refresh()
                    if (languageChanged) refreshSelection(selected.value)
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
                val pruned = HomeFilters.normalize(HomeFilters.prune(current, sources))
                if (pruned != current) {
                    selected.value = pruned
                    settings.setSelectedSourceIds(language.value.code, pruned?.toList())
                }
            }
        }
    }

    /** Turns one source pill on or off and stores the choice for this language. */
    fun toggleSource(id: String) {
        val selection = HomeFilters.toggle(selected.value, state.value.sources, id)
        persistSelection(selection)
        refreshSelection(selection)
    }

    /** Clears the filter so every source for the language is shown again. */
    fun clearSources() {
        persistSelection(null)
        refreshSelection(null)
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
        val selectionLanguage = language.value.code
        val normalized = HomeFilters.normalize(ids)
        selected.value = normalized
        archiveExhausted.value = false
        viewModelScope.launch {
            settings.setSelectedSourceIds(selectionLanguage, normalized?.toList())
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
        val archivedLanguage = language.value.code
        val archivedSources = selected.value
        archiveLoading.value = true
        viewModelScope.launch {
            try {
                if (!networkMonitor.isOnline.first()) return@launch
                if (networkMonitor.isMetered() && !settings.current().allowMobileData) {
                    return@launch
                }
                val report = refreshCoordinator.archive(
                    language = archivedLanguage,
                    sourceIds = archivedSources,
                    reason = ArchiveReason.Depth,
                    foreground = true,
                    maxPages = 2
                ).getOrNull() ?: return@launch
                if (language.value.code == archivedLanguage && selected.value == archivedSources) {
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
        refreshSelection(selected.value, prefetchBodiesAfter = true)
    }

    private fun refreshSelection(
        sourceIds: Set<String>?,
        refreshLanguage: String = language.value.code,
        prefetchBodiesAfter: Boolean = false
    ) {
        if (refreshing.value) {
            refreshQueued = true
            queuedRefreshSources = sourceIds
            queuedRefreshLanguage = refreshLanguage
            queuedBodyPrefetch = queuedBodyPrefetch || prefetchBodiesAfter
            return
        }
        if (sourceIds?.isEmpty() == true) return
        refreshing.value = true
        viewModelScope.launch {
            refreshProgress.value = 0f
            var discovered = false
            var fastSources = 0
            var requestedSources = sourceIds
            var requestedLanguage = refreshLanguage
            var shouldPrefetchBodies = prefetchBodiesAfter
            try {
                do {
                    refreshQueued = false
                    queuedRefreshSources = null
                    queuedRefreshLanguage = null
                    shouldPrefetchBodies = shouldPrefetchBodies || queuedBodyPrefetch
                    queuedBodyPrefetch = false
                    refreshProgress.value = 0f
                    discovered = false
                    fastSources = 0
                    if (requestedSources?.isEmpty() != true) {
                        if (!networkAllowsRefresh()) return@launch
                        sourceRepository.refresh()
                        val fast = discover(
                            force = true,
                            browserDiscovery = BrowserDiscovery.Exclude,
                            sourceIds = requestedSources,
                            languageCode = requestedLanguage,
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
                            discover(
                                force = true,
                                browserDiscovery = BrowserDiscovery.Only,
                                sourceIds = requestedSources,
                                languageCode = requestedLanguage
                            )
                        }
                    }
                    if (refreshQueued) {
                        requestedSources = queuedRefreshSources
                        requestedLanguage = checkNotNull(queuedRefreshLanguage)
                    }
                } while (refreshQueued)
            } finally {
                refreshing.value = false
                refreshProgress.value = 0f
                refreshQueued = false
                queuedRefreshSources = null
                queuedRefreshLanguage = null
                queuedBodyPrefetch = false
            }
            if (!discovered) return@launch
            if (shouldPrefetchBodies) prefetchBodies(requestedLanguage)
            if (fastSources > 0) {
                viewModelScope.launch {
                    discover(
                        force = true,
                        browserDiscovery = BrowserDiscovery.Only,
                        sourceIds = requestedSources,
                        languageCode = requestedLanguage
                    )
                }
            }
        }
    }

    /** Refreshes due sources quietly after the feed has painted. */
    private fun refreshOnOpen() {
        val refreshLanguage = language.value.code
        val refreshSources = selected.value
        viewModelScope.launch {
            if (refreshing.value || !networkAllowsRefresh()) return@launch
            syncing.value = true
            var discovered = false
            var fastSources = 0
            try {
                sourceRepository.refresh()
                val fast = discover(
                    force = false,
                    browserDiscovery = BrowserDiscovery.Exclude,
                    sourceIds = refreshSources,
                    languageCode = refreshLanguage
                )
                discovered = fast.isSuccess
                fastSources = fast.getOrNull()?.sourcesVisited ?: 0
                if (discovered && fastSources == 0) {
                    discover(
                        force = false,
                        browserDiscovery = BrowserDiscovery.Only,
                        sourceIds = refreshSources,
                        languageCode = refreshLanguage
                    )
                }
                if (discovered && fastSources > 0) {
                    discover(
                        force = false,
                        browserDiscovery = BrowserDiscovery.Only,
                        sourceIds = refreshSources,
                        languageCode = refreshLanguage
                    )
                }
            } finally {
                syncing.value = false
            }
        }
    }

    private suspend fun discover(
        force: Boolean,
        browserDiscovery: BrowserDiscovery,
        sourceIds: Set<String>? = selected.value,
        languageCode: String = language.value.code,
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

    private fun prefetchBodies(languageCode: String) {
        viewModelScope.launch {
            if (!networkAllowsRefresh() || !settings.current().preloadArticles) return@launch
            bodyPrefetch.prefetch(languageCode)
        }
    }

    private suspend fun networkAllowsRefresh(): Boolean =
        networkMonitor.isOnline.first() &&
            (!networkMonitor.isMetered() || settings.current().allowMobileData)
}
