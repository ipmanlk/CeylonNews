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
import xyz.navinda.ceylonnews.data.model.ArticleEntity
import xyz.navinda.ceylonnews.data.model.Language
import xyz.navinda.ceylonnews.data.model.SearchResultItem
import xyz.navinda.ceylonnews.data.repository.CardMenuState
import xyz.navinda.ceylonnews.data.repository.LibraryRepository
import xyz.navinda.ceylonnews.data.repository.SearchRepository
import xyz.navinda.ceylonnews.data.repository.SourceRepository
import xyz.navinda.ceylonnews.data.repository.toMenuArticle
import xyz.navinda.ceylonnews.data.settings.SettingsRepository
import xyz.navinda.ceylonnews.ui.common.HomeFilters
import xyz.navinda.ceylonnews.ui.common.SourcePill

/** The search field, the recent list and the language the search is scoped to. */
data class SearchUiState(
    val query: String = "",
    val submitted: String = "",
    val recent: List<String> = emptyList(),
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
    val languageFilter: Language? = null,
    val allLanguages: Boolean = false,
    val effectiveLanguage: Language = Language.En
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
    private val allLanguages = MutableStateFlow(false)
    private val filteredSources = MutableStateFlow(emptySet<String>())
    private val languageOverride = MutableStateFlow<Language?>(null)
    private var recordedQuery: String? = null

    private val availableSources: Flow<List<SourcePill>> =
        combine(
            allLanguages,
            languageOverride,
            language,
            sourceRepository.observeAll()
        ) { all, override, fallback, sources ->
            if (all) {
                sources.map { SourcePill(it.id, it.name) }
            } else {
                HomeFilters.sourcesFor(sources, override ?: fallback)
            }
        }

    private data class Filters(
        val sources: List<SourcePill> = emptyList(),
        val selected: Set<String> = emptySet(),
        val override: Language? = null,
        val allLanguages: Boolean = false,
        val effectiveLanguage: Language = Language.En
    )

    private data class SuggestionInput(
        val text: String,
        val recent: List<String>,
        val language: Language,
        val allLanguages: Boolean
    )

    private data class SuggestionScope(val language: Language, val allLanguages: Boolean)

    private val suggestionScope = combine(
        languageOverride,
        allLanguages,
        language
    ) { override, all, fallback ->
        SuggestionScope(language = override ?: fallback, allLanguages = all)
    }

    private val filters: Flow<Filters> =
        combine(
            availableSources,
            filteredSources,
            languageOverride,
            language,
            allLanguages
        ) { sources, selected, override, fallback, all ->
            Filters(sources, selected, override, all, fallback)
        }

    /** The result filters, separate from the search state so they never hold up its first paint. */
    val filterState: StateFlow<SearchFilterState> = filters.map { filter ->
        SearchFilterState(
            sources = filter.sources,
            selectedSourceIds = filter.selected,
            languageFilter = filter.override,
            allLanguages = filter.allLanguages,
            effectiveLanguage = filter.effectiveLanguage
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SearchFilterState())

    /**
     * Local completions for the half-typed query, from recent searches, source
     * names in the active language, and saved and read titles. A separate flow
     * so suggestions never hold up the search state. No endpoint.
     */
    val suggestions: StateFlow<List<QuerySuggestion>> = combine(
        combine(query, settings.settings, suggestionScope) { text, stored, scope ->
            SuggestionInput(
                text = text,
                recent = stored.recentSearches,
                language = scope.language,
                allLanguages = scope.allLanguages
            )
        },
        sourceRepository.observeAll(),
        libraryRepository.observeSavedTitles(),
        libraryRepository.observeHistoryTitles()
    ) { input, all, saved, history ->
        val sources = if (input.allLanguages) {
            all.map { it.name }
        } else {
            HomeFilters.sourcesFor(all, input.language).map { it.name }
        }
        val historyTitles = if (input.allLanguages) {
            history.map { it.title }
        } else {
            history.filter { it.language == input.language.code }.map { it.title }
        }
        suggestQueries(
            input = input.text,
            recent = input.recent,
            sources = sources,
            saved = saved,
            history = historyTitles
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** The long-press menu, shared with the feed and saved. */
    val menu = CardMenuState(libraryRepository, viewModelScope)

    val state: StateFlow<SearchUiState> = combine(
        query,
        submitted,
        settings.settings,
        language
    ) { text, accepted, stored, current ->
        SearchUiState(
            query = text,
            submitted = accepted,
            recent = stored.recentSearches,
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
                    sourceRepository.refresh()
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
            availableSources.collect { sources ->
                val pruned = HomeFilters.prune(filteredSources.value, sources)
                if (pruned != filteredSources.value) filteredSources.value = pruned
            }
        }
        viewModelScope.launch {
            languageOverride.collect { override ->
                if (override != null) sourceRepository.refresh()
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    val results: Flow<PagingData<SearchResultItem>> =
        combine(
            submitted,
            allLanguages,
            languageOverride,
            language,
            filteredSources
        ) { text, all, override, fallback, sources ->
            val selectedLanguage: Language? = if (all) null else override ?: fallback
            Triple(text, selectedLanguage, sources)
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

    /** Accepts the field text now, so the keyboard action does not wait for the debounce. */
    fun submitQuery() {
        val text = query.value.trim()
        if (text.isNotEmpty()) submitted.value = text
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

    /** Overrides the result language, or searches every language with null. */
    fun setLanguageFilter(filter: Language?) {
        if (filter == null) {
            allLanguages.value = true
            languageOverride.value = null
        } else {
            allLanguages.value = false
            languageOverride.value = filter
        }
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
