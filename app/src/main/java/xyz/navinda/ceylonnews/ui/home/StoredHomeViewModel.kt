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
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import xyz.navinda.ceylonnews.data.feed.FeedRequest
import xyz.navinda.ceylonnews.data.feed.FeedScroll
import xyz.navinda.ceylonnews.data.model.FeedDensity
import xyz.navinda.ceylonnews.data.model.FeedItem
import xyz.navinda.ceylonnews.data.model.Language
import xyz.navinda.ceylonnews.data.model.ResumeEntry
import xyz.navinda.ceylonnews.data.repository.CardMenuState
import xyz.navinda.ceylonnews.data.repository.LibraryRepository
import xyz.navinda.ceylonnews.data.repository.SourceRepository
import xyz.navinda.ceylonnews.data.repository.toMenuArticle
import xyz.navinda.ceylonnews.data.settings.SettingsRepository
import xyz.navinda.ceylonnews.ingest.timeline.FeedScreen
import xyz.navinda.ceylonnews.ingest.timeline.FooterState
import xyz.navinda.ceylonnews.ingest.timeline.NetworkState
import xyz.navinda.ceylonnews.ui.common.HomeFilters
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

/** Owns the stored Home feed, its language, source filter and stale-content state. */
@HiltViewModel
class StoredHomeViewModel @Inject constructor(
    gateway: FeedGateway,
    refresh: FeedRefreshGateway,
    reads: FeedReadLookup,
    network: FeedNetwork,
    resumeSource: ResumeSource,
    private val settings: SettingsRepository,
    private val sourceRepository: SourceRepository,
    private val savedState: SavedStateHandle,
    appScope: CoroutineScope,
    libraryRepository: LibraryRepository
) : ViewModel() {
    private val language = MutableStateFlow(Language.En)
    private val configuredSources = MutableStateFlow<Set<String>?>(null)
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

    val menu = CardMenuState(libraryRepository, viewModelScope)

    private val availableSources: StateFlow<List<SourcePill>> =
        combine(language, sourceRepository.observeAll(), configuredSources) {
                lang,
                all,
                chosen
                ->
                HomeFilters.visibleSources(HomeFilters.sourcesFor(all, lang), chosen)
            }
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val feedSources: Flow<Set<String>?> =
        combine(configuredSources, selected) { configured, active ->
            HomeFilters.effectiveFeedSources(configured, active)
        }
            .distinctUntilChanged()

    private data class HomeBase(val ui: HomeUiState, val anyRead: Boolean)

    private val homeBase: Flow<HomeBase> =
        combine(language, availableSources, selected, hideRead, density) {
                lang,
                sources,
                chosen,
                hidden,
                compact
                ->
                HomeBase(
                    ui = HomeUiState(
                        language = lang,
                        sources = sources,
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
            settings.settings.collect { stored ->
                val storedLanguage = Language.fromCode(stored.language)
                    .takeIf { it != Language.Unknown }
                    ?: Language.En
                val storedSources = HomeFilters.normalize(
                    stored.sourcesFor(storedLanguage.code)?.toSet()
                )
                val languageChanged = initialized && language.value != storedLanguage
                val sourcesChanged = initialized && configuredSources.value != storedSources
                val hideChanged = initialized && lastHideRead != stored.hideRead
                language.value = storedLanguage
                configuredSources.value = storedSources
                hideRead.value = stored.hideRead
                density.value = stored.feedDensity
                lastHideRead = stored.hideRead
                if (!initialized) {
                    initialized = true
                    selected.value = null
                    sourceRepository.refresh()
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
                        controller.pullRefresh()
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
                    controller.pullRefresh()
                }
            }
        }
    }

    /** Toggles the temporary feed filter among enabled sources. */
    fun toggleSource(id: String) {
        selected.value = HomeFilters.toggle(selected.value, state.value.sources, id)
        configure()
        controller.pullRefresh()
    }

    /** Shows all sources enabled for the current language. */
    fun clearSources() {
        selected.value = null
        configure()
        controller.pullRefresh()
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

    fun onNetworkChanged(status: NetworkState) {
        controller.onNetworkChanged(status)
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
