package xyz.navinda.ceylonnews.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.PagingData
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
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

    private val configuredSources = MutableStateFlow<Set<String>?>(null)
    private val selected = MutableStateFlow<Set<String>?>(null)
    private val refreshing = MutableStateFlow(false)
    private val refreshFailed = MutableStateFlow(false)
    private val refreshProgress = MutableStateFlow(0f)
    val progress: StateFlow<Float> = refreshProgress.asStateFlow()
    private val syncing = MutableStateFlow(false)
    private val archiveLoading = MutableStateFlow(false)
    private val archiveExhausted = MutableStateFlow(false)
    private var initialized = false
    private var startupRefreshStarted = false
    private var refreshQueued = false
    private var queuedRefreshSources: Set<String>? = null
    private var queuedRefreshLanguage: String? = null
    private var queuedBodyPrefetch = false

    val menu = CardMenuState(libraryRepository, viewModelScope)

    private val hideRead: Flow<Boolean> =
        settings.settings.map { it.hideRead }.distinctUntilChanged()

    private val density: Flow<FeedDensity> =
        settings.settings.map { it.feedDensity }.distinctUntilChanged()

    private val feedSourceIds = combine(configuredSources, selected) { configured, active ->
        HomeFilters.effectiveFeedSources(configured, active)
    }.distinctUntilChanged()

    private val hasReadStories: Flow<Boolean> =
        homeHasReadStories(hideRead, language, feedSourceIds, feedRepository)

    private val availableSources: Flow<List<SourcePill>> =
        combine(language, sourceRepository.observeAll(), configuredSources) { lang, all, chosen ->
            HomeFilters.visibleSources(HomeFilters.sourcesFor(all, lang), chosen)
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
            .combine(feedSourceIds) { current, feedSources ->
                current.copy(feedSourceIds = feedSources)
            }
            .combine(hasReadStories) { current, hasRead ->
                current.copy(hasReadStories = hasRead)
            }
            .combine(refreshing) { current, isRefreshing ->
                current.copy(refreshing = isRefreshing)
            }
            .combine(refreshFailed) { current, failed ->
                current.copy(refreshFailed = failed)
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

    /** The newest unfinished article, independent of the feed state. */
    val resume: StateFlow<ResumeEntry?> = libraryRepository.observeResume()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val feed: Flow<PagingData<FeedItem>> =
        homeFeedFlow(language, feedSourceIds, hideRead, feedRepository, viewModelScope)

    init {
        viewModelScope.launch {
            settings.settings.collect { stored ->
                val storedLanguage = Language.fromCode(stored.language)
                    .takeIf { it != Language.Unknown }
                    ?: Language.En
                val storedSources = HomeFilters.normalize(
                    stored.sourcesFor(storedLanguage.code)?.toSet()
                )
                if (!initialized || language.value != storedLanguage) {
                    val languageChanged = initialized
                    initialized = true
                    language.value = storedLanguage
                    configuredSources.value = storedSources
                    selected.value = null
                    archiveExhausted.value = false
                    sourceRepository.refresh()
                    if (languageChanged) refreshSelection(currentFeedSources(), storedLanguage.code)
                } else if (configuredSources.value != storedSources) {
                    configuredSources.value = storedSources
                    archiveExhausted.value = false
                    refreshSelection(currentFeedSources(), storedLanguage.code)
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
                    archiveExhausted.value = false
                    refreshSelection(currentFeedSources())
                }
            }
        }
    }

    /** Toggles the temporary feed filter among enabled sources. */
    fun toggleSource(id: String) {
        val selection = HomeFilters.toggle(selected.value, state.value.sources, id)
        selected.value = selection
        archiveExhausted.value = false
        refreshSelection(currentFeedSources())
    }

    /** Shows all sources enabled for the current language. */
    fun clearSources() {
        selected.value = null
        archiveExhausted.value = false
        refreshSelection(currentFeedSources())
    }

    fun openMenu(item: FeedItem) {
        menu.open(item.article.toMenuArticle(item.isRead), item.article)
    }

    /** Stores the Hide-read choice so the feed keeps it across restarts. */
    fun setHideRead(hide: Boolean) {
        viewModelScope.launch {
            settings.setHideRead(hide)
        }
    }

    suspend fun positionOf(articleId: String): Int? = positionOfArticle(
        feedRepository,
        language.value,
        currentFeedSources(),
        settings.current().hideRead,
        articleId
    )

    fun loadOlder() {
        if (archiveLoading.value) return
        val archivedLanguage = language.value.code
        val archivedSources = currentFeedSources()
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
                if (language.value.code == archivedLanguage &&
                    currentFeedSources() == archivedSources
                ) {
                    archiveExhausted.value = report.exhausted
                }
            } finally {
                archiveLoading.value = false
            }
        }
    }

    /** Refreshes the feed and starts article body prefetch. */
    fun refreshFeed() {
        refreshSelection(currentFeedSources(), prefetchBodiesAfter = true)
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
            refreshFailed.value = false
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
                        if (!canRefreshNow(networkMonitor, settings)) return@launch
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
                refreshFailed.value = !discovered
                refreshing.value = false
                refreshProgress.value = 0f
                refreshQueued = false
                queuedRefreshSources = null
                queuedRefreshLanguage = null
                queuedBodyPrefetch = false
            }
            if (!discovered) return@launch
            if (shouldPrefetchBodies) {
                prefetchBodies(
                    viewModelScope,
                    bodyPrefetch,
                    networkMonitor,
                    settings,
                    requestedLanguage
                )
            }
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

    fun consumeRefreshFailure() {
        refreshFailed.value = false
    }

    private fun currentFeedSources(): Set<String>? =
        HomeFilters.effectiveFeedSources(configuredSources.value, selected.value)

    /** Refreshes due sources quietly after the feed has painted. */
    private fun refreshOnOpen() {
        val refreshLanguage = language.value.code
        val refreshSources = currentFeedSources()
        viewModelScope.launch {
            if (refreshing.value || !canRefreshNow(networkMonitor, settings)) return@launch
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
        sourceIds: Set<String>? = currentFeedSources(),
        languageCode: String = language.value.code,
        onSourceFinished: ((done: Int, total: Int) -> Unit)? = null
    ): Result<RefreshReport> =
        discoverFeed(
            refreshCoordinator,
            force,
            browserDiscovery,
            sourceIds,
            languageCode,
            onSourceFinished
        )
}
