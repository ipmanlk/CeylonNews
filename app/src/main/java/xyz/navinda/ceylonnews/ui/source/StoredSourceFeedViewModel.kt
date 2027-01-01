package xyz.navinda.ceylonnews.ui.source

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.PagingData
import androidx.paging.cachedIn
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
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
import xyz.navinda.ceylonnews.data.feed.FeedRequest
import xyz.navinda.ceylonnews.data.feed.FeedScroll
import xyz.navinda.ceylonnews.data.health.SourceHealthRepository
import xyz.navinda.ceylonnews.data.health.SourceOutage
import xyz.navinda.ceylonnews.data.library.LibrarySource
import xyz.navinda.ceylonnews.data.library.SourceCatalog
import xyz.navinda.ceylonnews.data.library.StoredCardMenuState
import xyz.navinda.ceylonnews.data.library.StoredLibraryRepository
import xyz.navinda.ceylonnews.data.model.FeedItem
import xyz.navinda.ceylonnews.data.model.Language
import xyz.navinda.ceylonnews.data.settings.SettingsRepository
import xyz.navinda.ceylonnews.ingest.timeline.FeedScreen
import xyz.navinda.ceylonnews.ingest.timeline.FooterState
import xyz.navinda.ceylonnews.ui.common.feed.FeedController
import xyz.navinda.ceylonnews.ui.common.feed.FeedGateway
import xyz.navinda.ceylonnews.ui.common.feed.FeedNetwork
import xyz.navinda.ceylonnews.ui.common.feed.FeedReadLookup
import xyz.navinda.ceylonnews.ui.common.feed.FeedRefreshGateway
import xyz.navinda.ceylonnews.ui.common.feed.FeedSavedKeys
import xyz.navinda.ceylonnews.ui.common.feed.FeedUiState
import xyz.navinda.ceylonnews.ui.common.feed.toMenuArticle

/**
 * One stored source feed. It starts from the requested language when the publisher
 * supports it, then the stored language, then the publisher's first supported language.
 */
@HiltViewModel
class StoredSourceFeedViewModel @Inject constructor(
    gateway: FeedGateway,
    refresh: FeedRefreshGateway,
    reads: FeedReadLookup,
    network: FeedNetwork,
    private val settings: SettingsRepository,
    private val sourceCatalog: SourceCatalog,
    private val sourceHealth: SourceHealthRepository? = null,
    private val savedState: SavedStateHandle,
    appScope: CoroutineScope,
    library: StoredLibraryRepository
) : ViewModel() {
    private val sourceId = MutableStateFlow("")
    private val storedLanguage = MutableStateFlow(Language.En)
    private val requestedLanguage = MutableStateFlow<Language?>(null)
    private val language = MutableStateFlow(Language.En)
    private val hideRead = MutableStateFlow(false)
    private var settingsLoaded = false
    private var pendingOpenRefresh = false
    private var feedConfigured = false
    private var lastHideRead = false
    private var resolveGeneration = 0L
    private val slotToken: String = savedState.get<String>(FeedSavedKeys.SOURCE_SLOT_TOKEN)
        ?: UUID.randomUUID().toString().also {
            savedState[FeedSavedKeys.SOURCE_SLOT_TOKEN] = it
        }

    private val controller = FeedController(
        gateway = gateway,
        refresh = refresh,
        reads = reads,
        network = network,
        scope = viewModelScope,
        closeScope = appScope
    )

    private val sources: StateFlow<List<LibrarySource>> =
        sourceCatalog.observeSources()
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val feedState: StateFlow<FeedUiState> = controller.state

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val outage: StateFlow<SourceOutage?> =
        combine(sourceId, language) { id, lang -> id to lang.code }
            .flatMapLatest { (id, code) ->
                sourceHealth?.outages(code)?.map { it[id] } ?: kotlinx.coroutines.flow.flowOf(null)
            }
            .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val feed: Flow<PagingData<FeedItem>> = controller.feed.cachedIn(viewModelScope)

    val progress: StateFlow<Float> = controller.state
        .map { it.progressFraction }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, 0f)

    val archiveLoading: StateFlow<Boolean> = controller.state
        .map { it.footer == FooterState.Loading }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val archiveExhausted: StateFlow<Boolean> = controller.state
        .map { it.footer is FooterState.End }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val state: StateFlow<SourceFeedUiState> =
        combine(sourceId, language, sources, feedState) { id, _, all, feed ->
            val name = all.firstOrNull { it.id == id }?.name.orEmpty()
            SourceFeedUiState(
                sourceId = id,
                sourceName = name,
                refreshing = feed.refreshing,
                archiveLoading = feed.footer == FooterState.Loading,
                archiveExhausted = feed.footer is FooterState.End
            )
        }
            .stateIn(viewModelScope, SharingStarted.Eagerly, SourceFeedUiState())

    val menu = StoredCardMenuState(library, viewModelScope)

    init {
        viewModelScope.launch {
            settings.settings.collect { stored ->
                val nextLanguage = Language.fromCode(stored.language)
                    .takeIf { it != Language.Unknown }
                    ?: Language.En
                val storedChanged = storedLanguage.value != nextLanguage
                val hideChanged = settingsLoaded && lastHideRead != stored.hideRead
                storedLanguage.value = nextLanguage
                hideRead.value = stored.hideRead
                lastHideRead = stored.hideRead
                if (!settingsLoaded) {
                    settingsLoaded = true
                    if (sourceId.value.isBlank()) language.value = nextLanguage
                } else if (storedChanged) {
                    requestedLanguage.value = null
                    if (sourceId.value.isBlank()) {
                        language.value = nextLanguage
                    } else {
                        resolveLanguage(refresh = false)
                    }
                } else if (hideChanged && sourceId.value.isNotBlank() && feedConfigured) {
                    configure()
                }
                if (pendingOpenRefresh && sourceId.value.isNotBlank()) {
                    pendingOpenRefresh = false
                    resolveLanguage(refresh = true)
                }
            }
        }
    }

    /**
     * Points the feed at one source. A result language travels with the route so the
     * first query already uses the language the reader searched.
     */
    fun openSource(id: String, requested: Language? = null) {
        val requestedCode = requested?.takeIf { it != Language.Unknown }
        val previousId = sourceId.value
        val changed = previousId != id
        val requestChanged = requestedLanguage.value != requestedCode
        if (!changed && !requestChanged && feedConfigured) return
        if (changed) {
            if (previousId.isNotBlank()) {
                savedState.remove<String>(FeedSavedKeys.SOURCE_LAST_STORY_ID)
            }
            feedConfigured = false
        }
        if (requestedCode != null) language.value = requestedCode
        requestedLanguage.value = requestedCode
        sourceId.value = id
        if (id.isBlank()) return
        if (settingsLoaded) {
            resolveLanguage(refresh = true)
        } else {
            pendingOpenRefresh = true
        }
    }

    private fun resolveLanguage(refresh: Boolean) {
        val targetId = sourceId.value
        val generation = ++resolveGeneration
        viewModelScope.launch {
            val supportedCodes = runCatching {
                sourceCatalog.refresh()
                sourceCatalog.observeSources().first()
                    .firstOrNull { it.id == targetId }
                    ?.languages
                    ?.toList()
                    .orEmpty()
            }.getOrDefault(emptyList())
            if (generation != resolveGeneration || sourceId.value != targetId) return@launch
            val resolved = sourceLanguageFor(
                stored = storedLanguage.value,
                requested = requestedLanguage.value,
                supportedCodes = supportedCodes
            )
            val changed = language.value != resolved
            if (changed) {
                language.value = resolved
            }
            if (!feedConfigured || changed || refresh) {
                configure()
                controller.refreshOnOpen()
            }
        }
    }

    /** The feed position of a story after rows were inserted around it. */
    suspend fun positionOf(articleId: String): Int? = controller.positionOf(articleId)

    /** Loads older stories for this source. */
    fun loadOlder() {
        controller.loadOlder()
    }

    /** Refreshes this source and starts a new session on success. */
    fun refreshSource() {
        if (sourceId.value.isBlank() || !feedConfigured) {
            if (sourceId.value.isNotBlank()) pendingOpenRefresh = true
            return
        }
        controller.pullRefresh()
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

    /** Opens the long-press menu for one row. */
    fun openMenu(item: FeedItem) {
        menu.open(item.toMenuArticle())
    }

    fun setHideRead(hide: Boolean) {
        viewModelScope.launch {
            settings.setHideRead(hide)
        }
    }

    fun onScroll(scroll: FeedScroll) {
        val storyId = scroll.firstVisibleId
            ?: scroll.visibleArticleIds.firstOrNull()
            ?: scroll.lastVisibleId
        if (scroll.atTop && storyId == null) {
            savedState.remove<String>(FeedSavedKeys.SOURCE_LAST_STORY_ID)
        } else if (storyId != null) {
            savedState[FeedSavedKeys.SOURCE_LAST_STORY_ID] = storyId
        }
        controller.onScroll(scroll)
    }

    fun onPause() {
        controller.onPause()
    }

    fun onResume() {
        controller.onResume()
    }

    private fun configure() {
        val id = sourceId.value
        if (id.isBlank()) return
        feedConfigured = true
        controller.configure(
            FeedRequest(
                slot = slotFor(id),
                screen = FeedScreen.SOURCE,
                language = language.value.code,
                sourceId = id,
                hideRead = hideRead.value,
                restoreArticleId = savedState.get<String>(FeedSavedKeys.SOURCE_LAST_STORY_ID)
            )
        )
    }

    private fun slotFor(id: String): String = "source:$id:$slotToken"

    override fun onCleared() {
        controller.close()
    }
}
