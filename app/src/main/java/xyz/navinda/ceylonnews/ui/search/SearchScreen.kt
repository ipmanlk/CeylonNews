package xyz.navinda.ceylonnews.ui.search

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.collectAsLazyPagingItems
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.data.model.ArticleEntity
import xyz.navinda.ceylonnews.data.model.Language
import xyz.navinda.ceylonnews.data.model.SearchResultItem
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.components.CnContentColumn
import xyz.navinda.ceylonnews.designsystem.components.CnEmptyState
import xyz.navinda.ceylonnews.designsystem.components.CnSearchBox
import xyz.navinda.ceylonnews.designsystem.components.CnSpinner
import xyz.navinda.ceylonnews.designsystem.components.CnText
import xyz.navinda.ceylonnews.designsystem.icons.PhosphorIcons
import xyz.navinda.ceylonnews.designsystem.tokens.CnSpacing
import xyz.navinda.ceylonnews.designsystem.tokens.CnType
import xyz.navinda.ceylonnews.ui.common.CardMenuDialog
import xyz.navinda.ceylonnews.ui.common.GlassHeader
import xyz.navinda.ceylonnews.ui.common.LibraryCutover
import xyz.navinda.ceylonnews.ui.common.LocalPlatformActions

/** Everything the search screen can ask the app to do. */
data class SearchActions(
    val onQueryChange: (String) -> Unit,
    val onClearQuery: () -> Unit,
    val onUseRecent: (String) -> Unit,
    val onRemoveRecent: (String) -> Unit,
    val onClearRecent: () -> Unit,
    val onOpenArticle: (String) -> Unit,
    val onOpenMenu: (ArticleEntity) -> Unit,
    val onOpenSource: (String, String, String?) -> Unit,
    val onToggleSource: (String) -> Unit,
    val onClearSources: () -> Unit,
    val onSelectLanguage: (Language?) -> Unit,
    val onSearch: () -> Unit = {}
)

@Composable
fun SearchRoute(
    onOpenArticle: (String) -> Unit,
    onOpenSource: (String, String, String?) -> Unit,
    scrollTick: Int = 0
) {
    if (LibraryCutover.ENABLED) {
        StoredSearchRoute(
            onOpenArticle = onOpenArticle,
            onOpenSource = onOpenSource,
            scrollTick = scrollTick
        )
    } else {
        LegacySearchRoute(
            onOpenArticle = onOpenArticle,
            onOpenSource = onOpenSource,
            scrollTick = scrollTick
        )
    }
}

@Composable
private fun LegacySearchRoute(
    onOpenArticle: (String) -> Unit,
    onOpenSource: (String, String, String?) -> Unit,
    scrollTick: Int = 0,
    viewModel: StoredSearchViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val suggestions by viewModel.suggestions.collectAsStateWithLifecycle()
    val filters by viewModel.filterState.collectAsStateWithLifecycle()
    val items = viewModel.results.collectAsLazyPagingItems()
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current

    LaunchedEffect(items.itemCount, items.loadState.refresh) {
        if (items.itemCount > 0 && items.loadState.refresh !is LoadState.Loading) {
            viewModel.recordResults()
        }
    }

    SearchScreen(
        state = state,
        items = items,
        focusRequester = focusRequester,
        actions = SearchActions(
            onQueryChange = viewModel::setQuery,
            onClearQuery = {
                viewModel.clearQuery()
                focusRequester.requestFocus()
            },
            onUseRecent = viewModel::useRecent,
            onRemoveRecent = viewModel::removeRecent,
            onClearRecent = viewModel::clearRecent,
            onOpenArticle = onOpenArticle,
            onOpenMenu = viewModel::openMenu,
            onOpenSource = onOpenSource,
            onToggleSource = viewModel::toggleSourceFilter,
            onClearSources = viewModel::clearSourceFilters,
            onSelectLanguage = viewModel::setLanguageFilter,
            onSearch = {
                viewModel.submitQuery()
                keyboard?.hide()
                focusManager.clearFocus()
            }
        ),
        scrollTick = scrollTick,
        suggestions = suggestions,
        filters = filters
    )
    CardMenuDialog(menu = viewModel.menu)
}

@Composable
private fun StoredSearchRoute(
    onOpenArticle: (String) -> Unit,
    onOpenSource: (String, String, String?) -> Unit,
    scrollTick: Int = 0,
    viewModel: StoredSearchViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val suggestions by viewModel.suggestions.collectAsStateWithLifecycle()
    val filters by viewModel.filterState.collectAsStateWithLifecycle()
    val items = viewModel.results.collectAsLazyPagingItems()
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current

    LaunchedEffect(items.itemCount, items.loadState.refresh) {
        if (items.itemCount > 0 && items.loadState.refresh !is LoadState.Loading) {
            viewModel.recordResults()
        }
    }

    SearchScreen(
        state = state,
        items = items,
        focusRequester = focusRequester,
        actions = SearchActions(
            onQueryChange = viewModel::setQuery,
            onClearQuery = {
                viewModel.clearQuery()
                focusRequester.requestFocus()
            },
            onUseRecent = viewModel::useRecent,
            onRemoveRecent = viewModel::removeRecent,
            onClearRecent = viewModel::clearRecent,
            onOpenArticle = onOpenArticle,
            onOpenMenu = viewModel::openMenu,
            onOpenSource = onOpenSource,
            onToggleSource = viewModel::toggleSourceFilter,
            onClearSources = viewModel::clearSourceFilters,
            onSelectLanguage = viewModel::setLanguageFilter,
            onSearch = {
                viewModel.submitQuery()
                keyboard?.hide()
                focusManager.clearFocus()
            }
        ),
        scrollTick = scrollTick,
        suggestions = suggestions,
        filters = filters
    )
    CardMenuDialog(menu = viewModel.menu)
}

@Composable
fun SearchScreen(
    state: SearchUiState,
    items: LazyPagingItems<SearchResultItem>,
    actions: SearchActions,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester? = null,
    scrollTick: Int = 0,
    suggestions: List<QuerySuggestion> = emptyList(),
    filters: SearchFilterState = SearchFilterState()
) {
    var headerHeight by rememberSaveable { mutableIntStateOf(0) }
    Box(modifier = modifier.fillMaxSize().imePadding()) {
        CnContentColumn {
            SearchContent(
                state = state,
                items = items,
                actions = actions,
                headerHeight = headerHeight,

                scrollTick = scrollTick,
                suggestions = suggestions,
                filters = filters
            )
        }
        SearchHeader(
            state = state,
            actions = actions,
            focusRequester = focusRequester,
            onHeight = { headerHeight = it }
        )
    }
}

@Composable
private fun SearchHeader(
    state: SearchUiState,
    actions: SearchActions,
    focusRequester: FocusRequester?,
    onHeight: (Int) -> Unit
) {
    GlassHeader(bottomPadding = CnSpacing.md, onHeight = onHeight) {
        CnSearchBox(
            value = state.query,
            onValueChange = actions.onQueryChange,
            placeholder = stringResource(R.string.search_placeholder),
            label = stringResource(R.string.search_label),
            onSearch = actions.onSearch,
            onClear = actions.onClearQuery,
            focusRequester = focusRequester,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun SearchContent(
    state: SearchUiState,
    items: LazyPagingItems<SearchResultItem>,
    actions: SearchActions,
    headerHeight: Int,
    modifier: Modifier = Modifier,
    scrollTick: Int = 0,
    suggestions: List<QuerySuggestion> = emptyList(),
    filters: SearchFilterState = SearchFilterState()
) {
    val refresh = items.loadState.refresh
    val platformActions = LocalPlatformActions.current
    val typing = state.query.isNotBlank() && (state.searching || !state.active)
    when {
        typing && suggestions.isNotEmpty() -> Suggestions(
            suggestions = suggestions,
            onUseSuggestion = actions.onUseRecent,
            modifier = modifier.padding(top = headerHeight.dp)
        )

        state.hint -> SearchMessage(
            text = stringResource(R.string.search_hint),
            modifier = modifier.padding(top = headerHeight.dp)
        )

        !state.active -> SearchLanding(
            recent = state.recent,
            filters = filters,
            actions = actions,
            modifier = modifier.padding(top = headerHeight.dp)
        )

        state.searching || (refresh is LoadState.Loading && items.itemCount == 0) ->
            Box(
                modifier = modifier
                    .fillMaxSize()
                    .padding(top = (headerHeight + 60).dp),
                contentAlignment = Alignment.TopCenter
            ) {
                SearchingRow()
            }

        refresh is LoadState.Error && items.itemCount == 0 -> SearchError(
            onRetry = items::retry,
            modifier = modifier.padding(top = headerHeight.dp)
        )

        items.itemCount == 0 && refresh is LoadState.NotLoading ->
            SearchNoResults(
                filters = filters,
                actions = actions,
                modifier = modifier.padding(top = headerHeight.dp)
            )

        else -> SearchResults(
            items = items,
            actions = actions,
            headerHeight = headerHeight,
            modifier = modifier,
            onOpenMenu = {
                platformActions.haptics.tick()
                actions.onOpenMenu(it)
            },
            scrollTick = scrollTick,
            query = state.submitted,
            filters = filters
        )
    }
}

@Composable
private fun SearchNoResults(
    filters: SearchFilterState,
    actions: SearchActions,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxSize()) {
        SearchFilterRows(
            filters = filters,
            onToggleSource = actions.onToggleSource,
            onClearSources = actions.onClearSources,
            onSelectLanguage = actions.onSelectLanguage
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentAlignment = Alignment.Center
        ) {
            CnEmptyState(
                message = stringResource(R.string.search_empty),
                icon = PhosphorIcons.magnifyingGlass,
                subMessage = stringResource(R.string.search_no_results_body)
            )
        }
    }
}

@Composable
private fun SearchMessage(text: String, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 32.dp),
        contentAlignment = Alignment.Center
    ) {
        CnText(
            text = text,
            style = CnType.textSm,
            color = LocalCnColors.current.textMuted,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
internal fun SearchingRow(modifier: Modifier = Modifier) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        CnSpinner(size = 24.dp)
        Spacer(modifier = Modifier.width(CnSpacing.md))
        CnText(
            text = stringResource(R.string.search_loading),
            style = CnType.textSm,
            color = LocalCnColors.current.textMuted
        )
    }
}

@Composable
private fun SearchError(onRetry: () -> Unit, modifier: Modifier = Modifier) {
    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        CnEmptyState(
            message = stringResource(R.string.search_error),
            icon = PhosphorIcons.warningCircle,
            actionLabel = stringResource(R.string.search_retry),
            onAction = onRetry
        )
    }
}
