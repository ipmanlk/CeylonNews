package xyz.navinda.ceylonnews.ui.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.PagingData
import androidx.paging.cachedIn
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import xyz.navinda.ceylonnews.data.db.SearchResultItem
import xyz.navinda.ceylonnews.data.db.entity.ArticleEntity
import xyz.navinda.ceylonnews.data.model.Language
import xyz.navinda.ceylonnews.data.repository.CardMenuState
import xyz.navinda.ceylonnews.data.repository.LibraryRepository
import xyz.navinda.ceylonnews.data.repository.SearchRepository
import xyz.navinda.ceylonnews.data.repository.SourceRepository
import xyz.navinda.ceylonnews.data.repository.toMenuArticle
import xyz.navinda.ceylonnews.data.settings.SettingsRepository
import xyz.navinda.ceylonnews.ui.home.HomeFilters
import xyz.navinda.ceylonnews.ui.home.SourcePill

/** The search field, the recent list and the language the search is scoped to. */
data class SearchUiState(
    val query: String = "",
    val submitted: String = "",
    val recent: List<String> = emptyList(),
    val sourceCount: Int = 0,
    val language: Language = Language.En
) {
    /** One or two characters: too short to search but no longer the first screen. */
    val hint: Boolean get() = query.trim().length in 1 until MIN_QUERY_LENGTH

    /** The query is long enough for the server. */
    val active: Boolean get() = query.trim().length >= MIN_QUERY_LENGTH

    /** The reader is still typing, so the answer on screen does not match the field. */
    val searching: Boolean get() = active && submitted != query.trim()

    companion object {
        const val MIN_QUERY_LENGTH = 3
    }
}

/** The visible result filters: sources, the selection and a language override. */
data class SearchFilterState(
    val sources: List<SourcePill> = emptyList(),
    val selectedSourceIds: Set<String> = emptySet(),
    val languageFilter: Language? = null
)

/**
 * Search. Each accepted query becomes a new pager, so a slow answer can never
 * overwrite a newer query, and the debounce keeps the server calm while the
 * reader types. A term enters the recent list only once results arrive.
 */
@OptIn(FlowPreview::class)
@HiltViewModel
class SearchViewModel @Inject constructor(
    private val searchRepository: SearchRepository,
    private val sourceRepository: SourceRepository,
    private val settings: SettingsRepository,
    private val libraryRepository: LibraryRepository
) : ViewModel() {
    private val query = MutableStateFlow("")
    private val submitted = MutableStateFlow("")
    private val language = MutableStateFlow(Language.En)
    private val sourceCount = MutableStateFlow(0)
    private val filteredSources = MutableStateFlow(emptySet<String>())
    private val languageOverride = MutableStateFlow<Language?>(null)
    private var recordedQuery: String? = null

    private val availableSources: Flow<List<SourcePill>> =
        combine(languageOverride, language, sourceRepository.observeAll()) {
                override,
                fallback,
                all
            ->
            HomeFilters.sourcesFor(all, override ?: fallback)
        }

    private data class Filters(
        val sources: List<SourcePill> = emptyList(),
        val selected: Set<String> = emptySet(),
        val override: Language? = null
    )

    private val filters: Flow<Filters> =
        combine(availableSources, filteredSources, languageOverride) {
                sources,
                selected,
                override
            ->
            Filters(sources, selected, override)
        }

    /** The result filters, separate from the search state so they never hold up its first paint. */
    val filterState: StateFlow<SearchFilterState> = filters.map { (sources, selected, override) ->
        SearchFilterState(
            sources = sources,
            selectedSourceIds = selected,
            languageFilter = override
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SearchFilterState())

    /**
     * Local completions for the half-typed query, from recent searches, source
     * names in the active language, and saved and read titles. A separate flow
     * so suggestions never hold up the search state. No endpoint.
     */
    val suggestions: StateFlow<List<QuerySuggestion>> = combine(
        query,
        settings.settings,
        sourceRepository.observeAll(),
        libraryRepository.observeSavedTitles(),
        libraryRepository.observeHistoryTitles()
    ) { text, stored, all, saved, history ->
        val current = Language.fromCode(stored.language)
            .takeIf { it != Language.Unknown }
            ?: Language.En
        suggestQueries(
            input = text,
            recent = stored.recentSearches,
            sources = HomeFilters.sourcesFor(all, current).map { it.name },
            saved = saved,
            history = history.filter { it.language == current.code }.map { it.title }
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** The long-press menu, shared with the feed and saved. */
    val menu = CardMenuState(libraryRepository, viewModelScope)

    val state: StateFlow<SearchUiState> = combine(
        query,
        submitted,
        settings.settings,
        language,
        sourceCount
    ) { text, accepted, stored, current, sources ->
        SearchUiState(
            query = text,
            submitted = accepted,
            recent = stored.recentSearches,
            sourceCount = sources,
            language = current
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SearchUiState())

    init {
        viewModelScope.launch {
            settings.settings.collect { stored ->
                val storedLanguage = Language.fromCode(stored.language)
                    .takeIf { it != Language.Unknown }
                    ?: Language.En
                if (language.value != storedLanguage) {
                    language.value = storedLanguage
                    sourceRepository.refresh(storedLanguage)
                }
            }
        }
        viewModelScope.launch {
            query.debounce(DEBOUNCE_MILLIS)
                .map { it.trim() }
                .distinctUntilChanged()
                .collect { submitted.value = it }
        }
        viewModelScope.launch {
            sourceRepository.observeAll().collect { sources ->
                val effective = languageOverride.value ?: language.value
                sourceCount.value = HomeFilters.sourcesFor(sources, language.value).size
                val pruned = HomeFilters.prune(
                    filteredSources.value,
                    HomeFilters.sourcesFor(sources, effective)
                )
                if (pruned != filteredSources.value) filteredSources.value = pruned
            }
        }
        viewModelScope.launch {
            languageOverride.collect { override ->
                if (override != null) sourceRepository.refresh(override)
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    val results: Flow<PagingData<SearchResultItem>> =
        combine(submitted, languageOverride, language, filteredSources) {
                text,
                override,
                fallback,
                sources
            ->
            Triple(text, override ?: fallback, sources)
        }.flatMapLatest { (text, current, sources) ->
            if (text.length < SearchUiState.MIN_QUERY_LENGTH) {
                flowOf(PagingData.empty())
            } else {
                searchRepository.pagingData(text, current, sources)
            }
        }
            .cachedIn(viewModelScope)

    fun setQuery(value: String) {
        query.value = value
    }

    /** Turns one source filter on or off; the selection stays while paging. */
    fun toggleSourceFilter(id: String) {
        filteredSources.value = filteredSources.value.toMutableSet().apply {
            if (!add(id)) remove(id)
        }
    }

    /** Clears the source filter so every source is searched again. */
    fun clearSourceFilters() {
        filteredSources.value = emptySet()
    }

    /** Overrides the result language, or follows settings again with null. */
    fun setLanguageFilter(filter: Language?) {
        languageOverride.value = filter
    }

    fun clearQuery() {
        query.value = ""
    }

    fun useRecent(value: String) {
        query.value = value
    }

    fun clearRecent() {
        viewModelScope.launch { settings.clearRecentSearches() }
    }

    fun removeRecent(value: String) {
        viewModelScope.launch { settings.removeRecentSearch(value) }
    }

    /** Stores the current query once a non-empty result set arrives. */
    fun recordResults() {
        val text = query.value.trim()
        if (text.length < SearchUiState.MIN_QUERY_LENGTH || text == recordedQuery) return
        recordedQuery = text
        viewModelScope.launch { settings.addRecentSearch(text) }
    }

    /** Opens the long-press menu for one result, resolving its read state first. */
    fun openMenu(article: ArticleEntity) {
        viewModelScope.launch {
            menu.open(article.toMenuArticle(libraryRead(article.id)), article)
        }
    }

    private suspend fun libraryRead(articleId: String): Boolean =
        runCatching { libraryRepository.isRead(articleId) }.getOrDefault(false)

    private companion object {
        const val DEBOUNCE_MILLIS = 300L
    }
}
