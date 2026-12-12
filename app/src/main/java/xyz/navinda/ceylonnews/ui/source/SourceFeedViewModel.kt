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
import xyz.navinda.ceylonnews.data.repository.FeedRefreshOperations
import xyz.navinda.ceylonnews.data.repository.FeedRepository
import xyz.navinda.ceylonnews.data.repository.LibraryRepository
import xyz.navinda.ceylonnews.data.repository.SourceRepository
import xyz.navinda.ceylonnews.data.repository.toMenuArticle
import xyz.navinda.ceylonnews.data.settings.SettingsRepository
import xyz.navinda.ceylonnews.platform.NetworkStatus

/**
 * One source's articles. It reuses the home feed's pager with a single source
 * id, starting from the language a result was opened with, then the stored
 * language, then the publisher's first supported language.
 */
@HiltViewModel
class SourceFeedViewModel @Inject constructor(
    private val feedRepository: FeedRepository,
    private val sourceRepository: SourceRepository,
    private val settings: SettingsRepository,
    private val refreshCoordinator: FeedRefreshOperations,
    private val networkMonitor: NetworkStatus,
    libraryRepository: LibraryRepository
) : ViewModel() {
    private val sourceId = MutableStateFlow("")
    private val storedLanguage = MutableStateFlow(Language.En)
    private val requestedLanguage = MutableStateFlow<Language?>(null)
    private val language = MutableStateFlow(Language.En)
    private val refreshing = MutableStateFlow(false)
    private var settingsLoaded = false
    private var pendingOpenRefresh = false
    private var refreshQueued = false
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
                val nextLanguage = Language.fromCode(stored.language)
                    .takeIf { it != Language.Unknown }
                    ?: Language.En
                val storedChanged = storedLanguage.value != nextLanguage
                storedLanguage.value = nextLanguage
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
                }
                if (pendingOpenRefresh) {
                    pendingOpenRefresh = false
                    resolveLanguage(refresh = true)
                }
            }
        }
    }

    /**
     * Points the pager at one source. A result language travels with the
     * route so the first query already uses the language the reader searched.
     */
    fun openSource(id: String, requested: Language? = null) {
        val requestedCode = requested?.takeIf { it != Language.Unknown }
        val changed = sourceId.value != id
        val requestChanged = requestedLanguage.value != requestedCode
        if (changed) archiveExhausted.value = false
        if (requestedCode != null) language.value = requestedCode
        requestedLanguage.value = requestedCode
        sourceId.value = id
        if (changed || requestChanged) {
            if (settingsLoaded) {
                resolveLanguage(refresh = true)
            } else {
                pendingOpenRefresh = true
            }
        }
    }

    /**
     * Chooses the requested language when the publisher supports it, then the
     * stored language, then the publisher's first language. The catalog is
     * loaded here so a source opened before the first language event still
     * resolves against its real language list.
     */
    private fun resolveLanguage(refresh: Boolean) {
        val targetId = sourceId.value
        if (targetId.isBlank()) return
        viewModelScope.launch {
            val supportedCodes = runCatching {
                sourceRepository.refresh()
                sourceRepository.observeAll().first()
                    .firstOrNull { it.id == targetId }
                    ?.languages
                    ?.split(',')
                    ?.map(String::trim)
                    .orEmpty()
            }.getOrDefault(emptyList())
            val resolved = sourceLanguageFor(
                stored = storedLanguage.value,
                requested = requestedLanguage.value,
                supportedCodes = supportedCodes
            )
            if (sourceId.value != targetId) return@launch
            val changed = language.value != resolved
            if (changed) {
                language.value = resolved
                archiveExhausted.value = false
            }
            if (refresh || changed) refreshSource()
        }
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
        val archivedLanguage = language.value.code
        if (id.isBlank() || archiveLoading.value) return
        archiveLoading.value = true
        viewModelScope.launch {
            try {
                if (!networkMonitor.isOnline.first()) return@launch
                if (networkMonitor.isMetered() && !settings.current().allowMobileData) {
                    return@launch
                }
                val report = refreshCoordinator.archive(
                    language = archivedLanguage,
                    sourceIds = setOf(id),
                    reason = ArchiveReason.Depth,
                    foreground = true,
                    maxPages = 2
                ).getOrNull() ?: return@launch
                if (sourceId.value == id && language.value.code == archivedLanguage) {
                    archiveExhausted.value = report.exhausted
                }
            } finally {
                archiveLoading.value = false
            }
        }
    }

    /** Refreshes this source while the screen can host browser extraction. */
    fun refreshSource() {
        if (sourceId.value.isBlank()) return
        if (!settingsLoaded) {
            pendingOpenRefresh = true
            return
        }
        if (refreshing.value) {
            refreshQueued = true
            return
        }
        refreshing.value = true
        viewModelScope.launch {
            try {
                do {
                    refreshQueued = false
                    val id = sourceId.value
                    val refreshLanguage = language.value.code
                    if (!networkMonitor.isOnline.first()) return@launch
                    if (networkMonitor.isMetered() && !settings.current().allowMobileData) {
                        return@launch
                    }
                    sourceRepository.refresh()
                    refreshCoordinator.refresh(
                        language = refreshLanguage,
                        sourceIds = setOf(id),
                        foreground = true,
                        force = true,
                        includeBodies = false
                    )
                } while (refreshQueued)
            } finally {
                refreshing.value = false
                refreshQueued = false
            }
        }
    }

    /** Opens the long-press menu for one row. */
    fun openMenu(item: FeedItem) {
        menu.open(item.article.toMenuArticle(item.isRead), item.article)
    }
}

/** The requested language first, then the stored one, within the publisher's list. */
internal fun sourceLanguageFor(
    stored: Language,
    requested: Language?,
    supportedCodes: List<String>
): Language = supportedSourceLanguage(
    stored = requested?.takeIf { it != Language.Unknown } ?: stored,
    supportedCodes = supportedCodes
)

/** The stored language when the publisher supports it, else its first language. */
internal fun supportedSourceLanguage(stored: Language, supportedCodes: List<String>): Language {
    val supported = supportedCodes.mapNotNull { code ->
        Language.fromCode(code).takeIf { it != Language.Unknown }
    }
    return when {
        supported.isEmpty() -> stored
        stored in supported -> stored
        else -> supported.first()
    }
}
