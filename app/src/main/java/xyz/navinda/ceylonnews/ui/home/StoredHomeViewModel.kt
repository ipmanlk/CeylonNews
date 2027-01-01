package xyz.navinda.ceylonnews.ui.home

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.PagingData
import androidx.paging.cachedIn
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import xyz.navinda.ceylonnews.data.feed.FeedRequest
import xyz.navinda.ceylonnews.data.feed.FeedScroll
import xyz.navinda.ceylonnews.data.health.SourceHealthRepository
import xyz.navinda.ceylonnews.data.library.SourceCatalog
import xyz.navinda.ceylonnews.data.library.StoredCardMenuState
import xyz.navinda.ceylonnews.data.library.StoredLibraryRepository
import xyz.navinda.ceylonnews.data.model.FeedDensity
import xyz.navinda.ceylonnews.data.model.FeedItem
import xyz.navinda.ceylonnews.data.model.Language
import xyz.navinda.ceylonnews.data.model.ResumeEntry
import xyz.navinda.ceylonnews.data.settings.SettingsRepository
import xyz.navinda.ceylonnews.data.settings.SourceChoice
import xyz.navinda.ceylonnews.data.settings.SourceSettingsCatalog
import xyz.navinda.ceylonnews.data.settings.UserSettings
import xyz.navinda.ceylonnews.ingest.timeline.FeedScreen
import xyz.navinda.ceylonnews.ingest.timeline.FooterState
import xyz.navinda.ceylonnews.ingest.timeline.NetworkState
import xyz.navinda.ceylonnews.ui.common.HomeFilters
import xyz.navinda.ceylonnews.ui.common.SourceChoiceRules
import xyz.navinda.ceylonnews.ui.common.SourcePill
import xyz.navinda.ceylonnews.ui.common.feed.FeedController
import xyz.navinda.ceylonnews.ui.common.feed.FeedFirstLoad
import xyz.navinda.ceylonnews.ui.common.feed.FeedGateway
import xyz.navinda.ceylonnews.ui.common.feed.FeedNetwork
import xyz.navinda.ceylonnews.ui.common.feed.FeedReadLookup
import xyz.navinda.ceylonnews.ui.common.feed.FeedRefreshGateway
import xyz.navinda.ceylonnews.ui.common.feed.FeedSavedKeys
import xyz.navinda.ceylonnews.ui.common.feed.FeedUiState
import xyz.navinda.ceylonnews.ui.common.feed.ResumeSource
import xyz.navinda.ceylonnews.ui.common.feed.toMenuArticle

/** Owns the stored Home feed, its language, source filter and stale-content state. */
@HiltViewModel
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class StoredHomeViewModel @Inject constructor(
    gateway: FeedGateway,
    refresh: FeedRefreshGateway,
    reads: FeedReadLookup,
    network: FeedNetwork,
    resumeSource: ResumeSource,
    private val settings: SettingsRepository,
    private val sourceCatalog: SourceCatalog,
    private val catalog: SourceSettingsCatalog,
    private val savedState: SavedStateHandle,
    appScope: CoroutineScope,
    library: StoredLibraryRepository,
    private val sourceHealth: SourceHealthRepository
) : ViewModel() {
    private val language = MutableStateFlow(Language.En)
    private val configuredSources = MutableStateFlow<Set<String>?>(null)
    private val sourceChoice = MutableStateFlow<SourceChoice>(SourceChoice.Recommended)
    private val activeCatalog = catalog.state
        .filterNotNull()
        .stateIn(viewModelScope, SharingStarted.Eagerly, catalog.state.value)
    private val selected = MutableStateFlow<Set<String>?>(null)
    private val hideRead = MutableStateFlow(false)
    private val density = MutableStateFlow(FeedDensity.Comfortable)
    private val hasAnyRead = reads.observeRows()
        .map { it.isNotEmpty() }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)
    private var initialized = false
    private var startupRefreshStarted = false
    private var lastHideRead = false

    private val controller = FeedController(
        gateway = gateway,
        refresh = refresh,
        reads = reads,
        network = network,
        scope = viewModelScope,
        closeScope = appScope
    )

    val feedState: StateFlow<FeedUiState> = controller.state

    val feed: Flow<PagingData<FeedItem>> = controller.feed.cachedIn(viewModelScope)

    val resume: StateFlow<ResumeEntry?> = resumeSource.observe()
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val progress: StateFlow<Float> = controller.state
        .map { it.progressFraction }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, 0f)

    val menu = StoredCardMenuState(library, viewModelScope)

    private val allSources: StateFlow<List<SourcePill>> =
        combine(language, sourceCatalog.observeSources()) { lang, all ->
            HomeFilters.publishersFor(all, lang)
        }
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val availableSources: StateFlow<List<SourcePill>> =
        combine(allSources, configuredSources) { all, chosen ->
            HomeFilters.visibleSources(all, chosen)
        }
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val outages = combine(language, feedState) { lang, feed ->
        lang.code to (feed.network == NetworkState.READY)
    }.distinctUntilChanged().flatMapLatest { (lang, online) ->
        if (online) sourceHealth.outages(lang) else flowOf(emptyMap())
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    private val feedSources: Flow<Set<String>?> =
        combine(configuredSources, selected) { configured, active ->
            HomeFilters.effectiveFeedSources(configured, active)
        }
            .distinctUntilChanged()

    private data class HomeBase(val ui: HomeUiState, val anyRead: Boolean)
    private data class HomeSourceView(
        val language: Language,
        val choice: SourceChoice,
        val all: List<SourcePill>,
        val visible: List<SourcePill>,
        val recommended: Set<String>
    )

    private val sourceView: Flow<HomeSourceView> =
        combine(language, sourceChoice, allSources, availableSources, activeCatalog) {
                lang,
                choice,
                all,
                visible,
                active
            ->
            val recommended = active?.recommended?.idsFor(lang.code).orEmpty()
            HomeSourceView(
                lang,
                SourceChoiceRules.effectiveChoice(
                    choice,
                    all,
                    recommended
                ),
                all,
                visible,
                recommended
            )
        }
    private val homeBase: Flow<HomeBase> =
        combine(sourceView, selected, hideRead, density, outages) {
                view,
                chosen,
                hidden,
                compact,
                sourceOutages
            ->
            HomeBase(
                ui = HomeUiState(
                    language = view.language,
                    sources = view.visible,
                    allSources = view.all,
                    outages = sourceOutages,
                    sourceChoice = view.choice,
                    recommendedIds = view.recommended,
                    selectedIds = chosen ?: emptySet(),
                    hideRead = hidden,
                    density = compact
                ),
                anyRead = false
            )
        }
            .combine(hasAnyRead) { base, anyRead ->
                base.copy(anyRead = anyRead)
            }
    val state: StateFlow<HomeUiState> =
        homeBase
            .combine(feedSources) { base, sources ->
                base.copy(ui = base.ui.copy(feedSourceIds = sources))
            }
            .combine(feedState) { base, feed ->
                base.copy(
                    ui = base.ui.copy(
                        refreshing = feed.refreshing,
                        refreshFailed = feed.refreshFailed,
                        syncing = feed.syncing,
                        archiveLoading = feed.footer == FooterState.Loading,
                        archiveExhausted = feed.footer is FooterState.End,
                        hasReadStories = base.ui.hideRead &&
                            base.anyRead &&
                            feed.hideRead &&
                            feed.firstLoad == FeedFirstLoad.EMPTY
                    )
                )
            }
            .map { it.ui }
            .stateIn(viewModelScope, SharingStarted.Eagerly, HomeUiState())

    init {
        viewModelScope.launch {
            if (catalog.state.value == null) runCatching { catalog.load() }
        }
        viewModelScope.launch {
            combine(settings.settings, activeCatalog.filterNotNull()) { stored, active ->
                val storedLanguage = Language.fromCode(stored.language)
                    .takeIf { it != Language.Unknown }
                    ?: Language.En
                val storedSources = HomeFilters.normalize(
                    stored.sourcesFor(
                        storedLanguage.code,
                        active.recommended
                    )
                )
                StoredSourceSettings(
                    stored = stored,
                    language = storedLanguage,
                    sources = storedSources
                )
            }.collect { sourceSettings ->
                val stored = sourceSettings.stored
                val storedLanguage = sourceSettings.language
                val storedSources = sourceSettings.sources
                val languageChanged = initialized && language.value != storedLanguage
                val sourcesChanged = initialized && configuredSources.value != storedSources
                val hideChanged = initialized && lastHideRead != stored.hideRead
                language.value = storedLanguage
                sourceChoice.value = stored.choiceFor(storedLanguage.code)
                configuredSources.value = storedSources
                hideRead.value = stored.hideRead
                density.value = stored.feedDensity
                lastHideRead = stored.hideRead
                if (!initialized) {
                    initialized = true
                    selected.value = null
                    sourceCatalog.refresh()
                    configure()
                    if (!startupRefreshStarted) {
                        startupRefreshStarted = true
                        controller.refreshOnOpen()
                    }
                } else {
                    if (languageChanged) {
                        selected.value = null
                    }
                    if (languageChanged || sourcesChanged) {
                        configure()
                        controller.refreshOnOpen()
                    } else if (hideChanged) {
                        configure()
                    }
                }
            }
        }
        viewModelScope.launch {
            availableSources.collect { sources ->
                val current = selected.value ?: return@collect
                val pruned = HomeFilters.normalize(HomeFilters.prune(current, sources))
                if (pruned != current) {
                    selected.value = pruned
                    configure()
                    controller.refreshOnOpen()
                }
            }
        }
    }

    private data class StoredSourceSettings(
        val stored: UserSettings,
        val language: Language,
        val sources: Set<String>?
    )

    /** Stores the reader's source choice for the current language. */
    fun setSourceChoice(choice: SourceChoice) {
        viewModelScope.launch {
            settings.setSourceChoice(language.value.code, choice)
        }
    }

    /** Toggles the temporary feed filter among enabled sources. */
    fun toggleSource(id: String) {
        selected.value = HomeFilters.toggle(selected.value, state.value.sources, id)
        configure()
        controller.refreshOnOpen()
    }

    /** Shows all sources enabled for the current language. */
    fun clearSources() {
        selected.value = null
        configure()
        controller.refreshOnOpen()
    }

    fun openMenu(item: FeedItem) {
        menu.open(item.toMenuArticle())
    }

    /** Stores the Hide-read choice so the feed keeps it across restarts. */
    fun setHideRead(hide: Boolean) {
        viewModelScope.launch {
            settings.setHideRead(hide)
        }
    }

    /** Pulls fresh stories for the active selection and starts a new session on success. */
    fun refreshFeed() {
        controller.pullRefresh()
    }

    fun loadOlder() {
        controller.loadOlder()
    }

    fun retryFooter() {
        controller.retryFooter()
    }

    fun keepLooking() {
        controller.keepLooking()
    }

    fun showSaved() {
        controller.showSaved()
    }

    /** Releases stories held by a background refresh or the new-stories shortcut. */
    fun releaseHeld() {
        controller.releaseHeld()
    }

    fun syncArrivals() {
        controller.syncArrivals()
    }

    fun refreshArrivals() {
        controller.refreshArrivals()
    }

    fun consumeRefreshFailure() {
        controller.consumeRefreshFailure()
    }

    fun onScroll(scroll: FeedScroll) {
        val storyId = scroll.firstVisibleId
            ?: scroll.visibleArticleIds.firstOrNull()
            ?: scroll.lastVisibleId
        if (scroll.atTop && storyId == null) {
            savedState.remove<String>(FeedSavedKeys.LAST_STORY_ID)
        } else if (storyId != null) {
            savedState[FeedSavedKeys.LAST_STORY_ID] = storyId
        }
        controller.onScroll(scroll)
    }

    fun onPause() {
        controller.onPause()
    }

    fun onResume() {
        controller.onResume()
    }

    suspend fun positionOf(articleId: String): Int? = controller.positionOf(articleId)

    private fun configure() {
        controller.configure(
            FeedRequest(
                slot = FeedRequest.DEFAULT_SLOT,
                screen = FeedScreen.HOME,
                language = language.value.code,
                selectedSources = HomeFilters.effectiveFeedSources(
                    configuredSources.value,
                    selected.value
                )
                    ?.takeIf { it.isNotEmpty() },
                hideRead = hideRead.value,
                restoreArticleId = savedState.get<String>(FeedSavedKeys.LAST_STORY_ID)
            )
        )
    }

    override fun onCleared() {
        controller.close()
    }
}
