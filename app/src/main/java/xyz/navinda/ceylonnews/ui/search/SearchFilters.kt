package xyz.navinda.ceylonnews.ui.search

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.data.model.Language
import xyz.navinda.ceylonnews.designsystem.components.CnPill
import xyz.navinda.ceylonnews.designsystem.tokens.CnSpacing
import xyz.navinda.ceylonnews.ui.common.feed.SourcePillsRow

/**
 * The visible result filters: source pills that toggle, and one language pill
 * per content language with an All reset. Clearing restores the unfiltered
 * list while the query stays.
 */
@Composable
internal fun SearchFilterRows(
    filters: SearchFilterState,
    onToggleSource: (String) -> Unit,
    onClearSources: () -> Unit,
    onSelectLanguage: (Language?) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxWidth()) {
        if (filters.sources.isNotEmpty()) {
            SourcePillsRow(
                sources = filters.sources,
                selectedIds = filters.selectedSourceIds,
                onToggle = onToggleSource,
                onClear = onClearSources
            )
        }
        SearchLanguageRow(
            filters = filters,
            onSelectLanguage = onSelectLanguage
        )
    }
}

/** The language scope shared by the result filters and the search landing. */
@Composable
internal fun SearchLanguageRow(
    filters: SearchFilterState,
    onSelectLanguage: (Language?) -> Unit,
    modifier: Modifier = Modifier
) {
    val allLabel = stringResource(R.string.search_language_all)
    val enLabel = stringResource(R.string.search_language_en)
    val siLabel = stringResource(R.string.search_language_si)
    val taLabel = stringResource(R.string.search_language_ta)
    val selectedLanguage = if (filters.allLanguages) {
        null
    } else {
        filters.languageFilter ?: filters.effectiveLanguage
    }
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(
            horizontal = CnSpacing.containerPadding,
            vertical = 4.dp
        ),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item(key = "language-all") {
            CnPill(
                text = allLabel,
                selected = filters.allLanguages,
                onClick = { onSelectLanguage(null) }
            )
        }
        items(
            items = listOf(
                Language.En to enLabel,
                Language.Si to siLabel,
                Language.Ta to taLabel
            ),
            key = { (language, _) -> language.code }
        ) { (language, label) ->
            CnPill(
                text = label,
                selected = !filters.allLanguages && selectedLanguage == language,
                onClick = { onSelectLanguage(language) }
            )
        }
    }
}
