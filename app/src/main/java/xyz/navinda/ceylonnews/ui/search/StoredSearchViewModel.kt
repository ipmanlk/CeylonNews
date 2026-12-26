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
import xyz.navinda.ceylonnews.data.library.LibraryMenuArticle
import xyz.navinda.ceylonnews.data.library.SourceCatalog
import xyz.navinda.ceylonnews.data.library.StoredCardMenu
import xyz.navinda.ceylonnews.data.library.StoredLibraryRepository
import xyz.navinda.ceylonnews.data.library.StoredSearchRepository
import xyz.navinda.ceylonnews.data.model.ArticleEntity
import xyz.navinda.ceylonnews.data.model.Language
import xyz.navinda.ceylonnews.data.model.SearchResultItem
import xyz.navinda.ceylonnews.data.settings.SettingsRepository
import xyz.navinda.ceylonnews.ui.common.HomeFilters
import xyz.navinda.ceylonnews.ui.common.SourcePill

/**
 * Search over the stored stories. Each accepted query becomes a new pager, so
 * a slow answer can never overwrite a newer one, and debounce keeps the query
 * calm while the reader types.
 */
@OptIn(FlowPreview::class)
@HiltViewModel
class StoredSearchViewModel @Inject constructor(
    private val searchRepository: StoredSearchRepository,
    private val sourceCatalog: SourceCatalog,
    private val settings: SettingsRepository,
    private val libraryRepository: StoredLibraryRepository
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
            sourceCatalog.observeSources()
        ) { all, override, fallback, sources ->
            if (all) {
                sources.map { SourcePill(it.id, it.name) }
            } else {
                val code = (override ?: fallback).code
                sources.filter { code in it.languages }
                    .map { SourcePill(it.id, it.name) }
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

    /** The result filters, separate from the search state so they never hold up paint. */
    val filterState: StateFlow<SearchFilterState> = filters.map { filter ->
        SearchFilterState(
            sources = filter.sources,
            selectedSourceIds = filter.selected,
            languageFilter = filter.override,
            allLanguages = filter.allLanguages,
            effectiveLanguage = filter.effectiveLanguage
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SearchFilterState())

    /** Local completions from recent searches, source names, saved and read titles. */
    val suggestions: StateFlow<List<QuerySuggestion>> = combine(
        combine(query, settings.settings, suggestionScope) { text, stored, scope ->
            SuggestionInput(
                text = text,
                recent = stored.recentSearches,
                language = scope.language,
                allLanguages = scope.allLanguages
            )
        },
        sourceCatalog.observeSources(),
        libraryRepository.observeSavedTitles(),
        libraryRepository.observeHistoryTitles()
    ) { input, all, saved, history ->
        val sources = if (input.allLanguages) {
            all.map { it.name }
        } else {
            all.filter { input.language.code in it.languages }.map { it.name }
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

    /** The long-press menu's actions and live state, ready for the shared menu. */
    val menu = StoredCardMenu(libraryRepository, viewModelScope)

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
        viewModelScope.launch { sourceCatalog.refresh() }
        viewModelScope.launch {
            settings.settings.collect { stored ->
                val storedLanguage = Language.fromCode(stored.language)
                    .takeIf { it != Language.Unknown }
                    ?: Language.En
                if (language.value != storedLanguage) {
                    language.value = storedLanguage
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
        }.cachedIn(viewModelScope)

    fun setQuery(value: String) {
        query.value = value
    }

    /** Accepts the field text now, so the keyboard action does not wait for the debounce. */
    fun submitQuery() {
        val text = query.value.trim()
        if (text.isNotEmpty()) submitted.value = text
    }

    fun toggleSourceFilter(id: String) {
        filteredSources.value = filteredSources.value.toMutableSet().apply {
            if (!add(id)) remove(id)
        }
    }

    fun clearSourceFilters() {
        filteredSources.value = emptySet()
    }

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
            val isRead = runCatching { libraryRepository.isRead(article.id) }.getOrDefault(false)
            menu.open(
                LibraryMenuArticle(
                    id = article.id,
                    title = article.title,
                    url = article.url,
                    sourceName = article.sourceName,
                    isRead = isRead
                )
            )
        }
    }

    private companion object {
        const val DEBOUNCE_MILLIS = 300L
    }
}
