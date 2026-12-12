package xyz.navinda.ceylonnews.ui.source

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.collectAsLazyPagingItems
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.data.model.CardRecipe
import xyz.navinda.ceylonnews.data.model.FeedItem
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.components.CnContentColumn
import xyz.navinda.ceylonnews.designsystem.components.CnIconButton
import xyz.navinda.ceylonnews.designsystem.components.CnText
import xyz.navinda.ceylonnews.designsystem.components.cnHazeSource
import xyz.navinda.ceylonnews.designsystem.icons.PhosphorIcons
import xyz.navinda.ceylonnews.designsystem.tokens.CnSpacing
import xyz.navinda.ceylonnews.designsystem.tokens.CnType
import xyz.navinda.ceylonnews.designsystem.tokens.LocalCnInsets
import xyz.navinda.ceylonnews.ui.common.CardMenuDialog
import xyz.navinda.ceylonnews.ui.common.GlassHeader
import xyz.navinda.ceylonnews.ui.common.KeyedScrollRestore
import xyz.navinda.ceylonnews.ui.common.LocalPlatformActions
import xyz.navinda.ceylonnews.ui.common.at
import xyz.navinda.ceylonnews.ui.common.feed.CnPullToRefresh
import xyz.navinda.ceylonnews.ui.common.feed.FeaturedCarousel
import xyz.navinda.ceylonnews.ui.common.feed.FeedCard
import xyz.navinda.ceylonnews.ui.common.feed.FeedEmptyState
import xyz.navinda.ceylonnews.ui.common.feed.FeedPlaceholderCard
import xyz.navinda.ceylonnews.ui.common.feed.FeedRow
import xyz.navinda.ceylonnews.ui.common.feed.HomeError
import xyz.navinda.ceylonnews.ui.common.feed.HomeFooter
import xyz.navinda.ceylonnews.ui.common.feed.HomeSkeleton
import xyz.navinda.ceylonnews.ui.common.feed.snapshotRows
import xyz.navinda.ceylonnews.ui.common.feed.sourceFeedRows

/** The source on screen. The name rides the navigation key from the tapped card. */
data class SourceFeedUiState(
    val sourceId: String = "",
    val sourceName: String = "",
    val refreshing: Boolean = false,
    val archiveLoading: Boolean = false,
    val archiveExhausted: Boolean = false
)

/** Everything the source feed can ask the app to do. */
data class SourceFeedActions(
    val onBack: () -> Unit,
    val onOpenArticle: (String) -> Unit,
    val onOpenMenu: (FeedItem) -> Unit,
    val onOpenSource: (String, String) -> Unit,
    val onRefresh: () -> Unit,
    val onLoadOlder: () -> Unit
)

@Composable
fun SourceFeedRoute(
    sourceId: String,
    sourceName: String,
    onBack: () -> Unit,
    onOpenArticle: (String) -> Unit,
    onOpenSource: (String, String) -> Unit,
    viewModel: SourceFeedViewModel = hiltViewModel()
) {
    LaunchedEffect(sourceId) { viewModel.openSource(sourceId) }
    val items = viewModel.feed.collectAsLazyPagingItems()
    val refreshing by viewModel.isRefreshing.collectAsStateWithLifecycle()
    SourceFeedScreen(
        state = SourceFeedUiState(
            sourceId = sourceId,
            sourceName = sourceName,
            refreshing = refreshing,
            archiveLoading = viewModel.archiveLoading.collectAsStateWithLifecycle().value,
            archiveExhausted = viewModel.archiveExhausted.collectAsStateWithLifecycle().value
        ),
        items = items,
        actions = SourceFeedActions(
            onBack = onBack,
            onOpenArticle = onOpenArticle,
            onOpenMenu = viewModel::openMenu,
            onOpenSource = onOpenSource,
            onRefresh = viewModel::refreshSource,
            onLoadOlder = viewModel::loadOlder
        ),
        resolvePosition = viewModel::positionOf
    )
    CardMenuDialog(menu = viewModel.menu)
}

@Composable
fun SourceFeedScreen(
    state: SourceFeedUiState,
    items: LazyPagingItems<FeedItem>,
    actions: SourceFeedActions,
    modifier: Modifier = Modifier,
    resolvePosition: suspend (String) -> Int? = { null }
) {
    val now = remember { System.currentTimeMillis() }
    // Held with a plain remember: the keyed scroll restore below owns
    // surviving dispose, and the built-in index saver would clamp against the
    // briefly empty reload and land the list somewhere wrong.
    val listState = remember { LazyListState() }
    val feedItems = remember(items.itemSnapshotList, items.itemCount) {
        List(items.itemCount) { index -> items.peek(index) }
    }
    val showEmpty = feedItems.isEmpty() && items.loadState.refresh !is LoadState.Loading
    val rows = remember(feedItems, showEmpty) {
        sourceFeedRows(items = feedItems, showEmpty = showEmpty)
    }
    val rowKeys = remember(rows) { rows.map(FeedRow::key) }
    val rowIndex = remember(rowKeys) { rowKeys.withIndex().associate { it.value to it.index } }
    val rowForSnapshot = remember(rows) { snapshotRows(rows) }
    var headerHeight by rememberSaveable { mutableIntStateOf(0) }
    KeyedScrollRestore(
        listState = listState,
        indexOfKey = { key -> rowIndex[key] ?: -1 },
        contentSettled = {
            items.loadState.refresh is LoadState.NotLoading &&
                items.itemCount > 0 &&
                items.loadState.append !is LoadState.Loading &&
                listState.layoutInfo.totalItemsCount == rowKeys.size
        },
        followingKeysOf = { key ->
            val index = rowIndex[key] ?: -1
            if (index < 0) {
                emptyList()
            } else {
                rowKeys.subList(index + 1, minOf(index + 9, rowKeys.size)).toList()
            }
        },
        missingRowIndex = { id ->
            resolvePosition(id)?.let { rowForSnapshot[it] }
        }
    )
    val platform = LocalPlatformActions.current
    val scrolled by remember {
        derivedStateOf {
            listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 10
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        CnPullToRefresh(
            refreshing = state.refreshing,
            onRefresh = {
                platform.haptics.tick()
                actions.onRefresh()
                items.refresh()
            },
            modifier = Modifier.fillMaxSize(),
            topOffset = headerHeight.dp
        ) {
            CnContentColumn {
                SourceFeedContent(
                    state = state,
                    items = items,
                    rows = rows,
                    actions = actions,
                    now = now,
                    listState = listState,
                    headerHeight = headerHeight,
                    onOpenMenu = {
                        platform.haptics.tick()
                        actions.onOpenMenu(it)
                    }
                )
            }
        }
        SourceFeedHeader(
            sourceName = state.sourceName,
            scrolled = scrolled,
            onBack = actions.onBack,
            onHeight = { headerHeight = it }
        )
    }
}

@Composable
private fun SourceFeedHeader(
    sourceName: String,
    scrolled: Boolean,
    onBack: () -> Unit,
    onHeight: (Int) -> Unit
) {
    val palette = LocalCnColors.current
    GlassHeader(scrolled = scrolled, onHeight = onHeight) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(CnSpacing.sm)
        ) {
            CnIconButton(
                icon = PhosphorIcons.arrowLeft,
                contentDescription = stringResource(R.string.article_back),
                onClick = onBack,
                tint = palette.textMain,
                autoMirror = true
            )
            CnText(
                text = sourceName,
                style = CnType.h1.copy(fontWeight = FontWeight.ExtraBold),
                color = palette.textMain,
                heading = true,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun SourceFeedContent(
    state: SourceFeedUiState,
    items: LazyPagingItems<FeedItem>,
    rows: List<FeedRow>,
    actions: SourceFeedActions,
    now: Long,
    listState: LazyListState,
    headerHeight: Int,
    onOpenMenu: (FeedItem) -> Unit
) {
    val refresh = items.loadState.refresh
    when {
        refresh is LoadState.Loading && items.itemCount == 0 ->
            HomeSkeleton(modifier = Modifier.padding(top = headerHeight.dp))

        refresh is LoadState.Error && items.itemCount == 0 ->
            Box(modifier = Modifier.fillMaxSize().padding(top = headerHeight.dp)) {
                HomeError(onRetry = items::retry)
            }

        else -> SourceFeedList(
            state = state,
            items = items,
            rows = rows,
            actions = actions,
            now = now,
            listState = listState,
            headerHeight = headerHeight,
            onOpenMenu = onOpenMenu
        )
    }
}

@Composable
private fun SourceFeedList(
    state: SourceFeedUiState,
    items: LazyPagingItems<FeedItem>,
    rows: List<FeedRow>,
    actions: SourceFeedActions,
    now: Long,
    listState: LazyListState,
    headerHeight: Int,
    onOpenMenu: (FeedItem) -> Unit
) {
    val insets = LocalCnInsets.current
    // The rows are built from the snapshot while card bodies use the paging
    // accessor so viewport hints can trigger the next page. Reading past the
    // end of a snapshot is unsafe while a filter change swaps the list.
    val readLabel = stringResource(R.string.home_read)
    val actionsLabel = stringResource(R.string.menu_actions_label)
    val sourceClickLabel = stringResource(R.string.menu_source_label)
    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .cnHazeSource(),
        contentPadding = PaddingValues(top = headerHeight.dp, bottom = insets.bodyBottom)
    ) {
        rows.forEach { row ->
            when (row) {
                FeedRow.Empty -> item(key = row.key, contentType = "empty") {
                    FeedEmptyState(isSourceFeed = true, onRefresh = actions.onRefresh)
                }

                is FeedRow.Carousel -> item(key = row.key, contentType = "featured") {
                    FeaturedCarousel(
                        items = row.stories,
                        now = now,
                        onOpenArticle = actions.onOpenArticle,
                        onOpenMenu = onOpenMenu,
                        onOpenSource = actions.onOpenSource,
                        readLabel = readLabel,
                        actionsLabel = actionsLabel,
                        sourceClickLabel = sourceClickLabel
                    )
                }

                is FeedRow.Story -> item(
                    key = row.key,
                    contentType = if (row.featured) "featured" else "compact"
                ) {
                    items.at(row.snapshotIndex)?.let { item ->
                        FeedCard(
                            index = row.snapshotIndex,
                            item = item,
                            now = now,
                            onClick = { actions.onOpenArticle(item.article.id) },
                            readLabel = readLabel,
                            actionsLabel = actionsLabel,
                            onLongPress = { onOpenMenu(item) },
                            sourceClickLabel = sourceClickLabel,
                            onOpenSource = actions.onOpenSource,
                            recipeOverride = if (row.featured) {
                                CardRecipe.Standard
                            } else {
                                CardRecipe.Compact
                            }
                        )
                    }
                }

                is FeedRow.Placeholder -> item(
                    key = row.key,
                    contentType = if (row.featured) "featured" else "compact"
                ) {
                    items.at(row.snapshotIndex)?.let { item ->
                        FeedCard(
                            index = row.snapshotIndex,
                            item = item,
                            now = now,
                            onClick = { actions.onOpenArticle(item.article.id) },
                            readLabel = readLabel,
                            actionsLabel = actionsLabel,
                            onLongPress = { onOpenMenu(item) },
                            sourceClickLabel = sourceClickLabel,
                            onOpenSource = actions.onOpenSource,
                            recipeOverride = if (row.featured) {
                                CardRecipe.Standard
                            } else {
                                CardRecipe.Compact
                            }
                        )
                    } ?: FeedPlaceholderCard(featured = row.featured)
                }

                FeedRow.Footer -> item(key = row.key, contentType = "footer") {
                    HomeFooter(
                        loadState = items.loadState,
                        itemCount = items.itemCount,
                        onRetry = items::retry,
                        onLoadOlder = actions.onLoadOlder,
                        archiveLoading = state.archiveLoading,
                        archiveExhausted = state.archiveExhausted,
                        autoLoadOlder = true
                    )
                }

                FeedRow.Pills, FeedRow.AllRead, is FeedRow.Resume, is FeedRow.MoreStories -> Unit
            }
        }
    }
}
