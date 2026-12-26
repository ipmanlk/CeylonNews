package xyz.navinda.ceylonnews.ui.search

import xyz.navinda.ceylonnews.data.model.Language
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
