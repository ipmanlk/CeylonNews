package xyz.navinda.ceylonnews.ui.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.collectAsLazyPagingItems
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.data.db.FeedItem
import xyz.navinda.ceylonnews.data.db.ResumeEntry
import xyz.navinda.ceylonnews.data.model.FeedDensity
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.components.CnContentColumn
import xyz.navinda.ceylonnews.designsystem.components.CnSectionTitle
import xyz.navinda.ceylonnews.designsystem.components.CnText
import xyz.navinda.ceylonnews.designsystem.components.cnHazeSource
import xyz.navinda.ceylonnews.designsystem.tokens.CnSpacing
import xyz.navinda.ceylonnews.designsystem.tokens.CnType
import xyz.navinda.ceylonnews.designsystem.tokens.LocalCnInsets
import xyz.navinda.ceylonnews.ui.common.CardMenuDialog
import xyz.navinda.ceylonnews.ui.common.Formatters
import xyz.navinda.ceylonnews.ui.common.GlassHeader
import xyz.navinda.ceylonnews.ui.common.KeyedScrollRestore
import xyz.navinda.ceylonnews.ui.common.LocalPlatformActions
import xyz.navinda.ceylonnews.ui.common.at

/** Everything the home screen can ask the app to do. */
data class HomeActions(
    val onToggleSource: (String) -> Unit,
    val onClearSources: () -> Unit,
    val onRefreshFeed: () -> Unit,
    val onLoadOlder: () -> Unit,
    val onOpenArticle: (String) -> Unit,
    val onSetHideRead: (Boolean) -> Unit,
    val onOpenMenu: (FeedItem) -> Unit,
    val onOpenSource: (String, String) -> Unit
)

@Composable
fun HomeRoute(
    onOpenArticle: (String) -> Unit,
    onOpenSource: (String, String) -> Unit,
    onNewStories: (Int) -> Unit = {},
    scrollTick: Int = 0,
    viewModel: HomeViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val items = viewModel.feed.collectAsLazyPagingItems()
    val resume by viewModel.resume.collectAsStateWithLifecycle()
    HomeScreen(
        state = state,
        items = items,
        resume = resume,
        actions = HomeActions(
            onToggleSource = viewModel::toggleSource,
            onClearSources = viewModel::clearSources,
            onRefreshFeed = viewModel::refreshFeed,
            onLoadOlder = viewModel::loadOlder,
            onOpenArticle = onOpenArticle,
            onSetHideRead = viewModel::setHideRead,
            onOpenMenu = viewModel::openMenu,
            onOpenSource = onOpenSource
        ),
        scrollTick = scrollTick,
        onNewStories = onNewStories
    )
    CardMenuDialog(menu = viewModel.menu)
}

@Composable
fun HomeScreen(
    state: HomeUiState,
    items: LazyPagingItems<FeedItem>,
    actions: HomeActions,
    modifier: Modifier = Modifier,
    scrollTick: Int = 0,
    onNewStories: (Int) -> Unit = {},
    resume: ResumeEntry? = null
) {
    val now = rememberHomeNow()
    // Held with a plain remember: the keyed scroll restore below owns
    // surviving dispose, and the built-in index saver would clamp against the
    // briefly empty reload and land the list somewhere wrong.
    val listState = remember { LazyListState() }
    val feedItems = items.itemSnapshotList.items
    val showAllRead = feedItems.isEmpty() && state.hideRead &&
        items.loadState.refresh !is LoadState.Loading
    val includeCarousel = state.density == FeedDensity.Comfortable
    // Rows keep their identity while the paging snapshot, resume card and
    // density stay put, so scrolling does not rebuild the list or hand the
    // carousel a new stories list.
    val rows = remember(feedItems, resume, showAllRead, includeCarousel) {
        homeFeedRows(
            items = feedItems,
            resume = resume,
            showAllRead = showAllRead,
            includeCarousel = includeCarousel
        )
    }
    val rowKeys = remember(rows) { rows.map(FeedRow::key) }
    val rowIndex = remember(rowKeys) { rowKeys.withIndex().associate { it.value to it.index } }
    var headerHeight by rememberSaveable { mutableIntStateOf(0) }
    KeyedScrollRestore(
        listState = listState,
        indexOfKey = { key -> rowIndex[key] ?: -1 },
        contentSettled = {
            items.loadState.refresh is LoadState.NotLoading && items.itemCount > 0 &&
                feedItems.size == items.itemCount &&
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
        scrollOffsetAdjustment = headerHeight.dp
    )
    val platform = LocalPlatformActions.current
    LaunchedEffect(scrollTick) {
        if (scrollTick > 0) listState.animateScrollToItem(0)
    }
    val scrolled by remember {
        derivedStateOf {
            listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 10
        }
    }
    val tracker = remember { NewStoriesTracker() }
    var newCount by remember { mutableIntStateOf(0) }
    LaunchedEffect(items, listState) {
        snapshotFlow {
            items.itemSnapshotList.items.firstOrNull()?.article?.id to
                listState.firstVisibleItemIndex
        }.collect { (topId, firstVisible) ->
            tracker.onSnapshot(
                topId,
                firstVisible,
                indexOfId = { id ->
                    items.itemSnapshotList.items.indexOfFirst { it.article.id == id }
                },
                isLiveRow = { index ->
                    items.itemSnapshotList.items.getOrNull(index)
                        ?.article?.discoveredVia == "feed"
                }
            )
            newCount = tracker.count
        }
    }
    LaunchedEffect(newCount) { onNewStories(newCount) }
    val localRefreshing = remember { mutableStateOf(false) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    LaunchedEffect(items) {
        snapshotFlow { items.loadState.refresh }.collect { refresh ->
            if (localRefreshing.value && refresh !is LoadState.Loading) {
                delay(400)
                localRefreshing.value = false
            }
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        CnPullToRefresh(
            refreshing = localRefreshing.value || state.refreshing,
            onRefresh = {
                localRefreshing.value = true
                platform.haptics.tick()
                actions.onRefreshFeed()
                items.refresh()
            },
            modifier = Modifier.cnHazeSource(),
            topOffset = headerHeight.dp
        ) {
            CnContentColumn {
                HomeContent(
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
        HomeHeader(
            scrolled = scrolled,
            date = Formatters.headerDate(now),
            onHeight = { headerHeight = it }
        )
        if (newCount > 0) {
            NewStoriesPill(
                count = newCount,
                onClick = {
                    platform.haptics.tick()
                    tracker.clear()
                    newCount = 0
                    scope.launch { listState.animateScrollToItem(0) }
                },
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = headerHeight.dp + 12.dp)
            )
        }
    }
}

@Composable
private fun HomeHeader(scrolled: Boolean, date: String, onHeight: (Int) -> Unit) {
    val palette = LocalCnColors.current
    GlassHeader(scrolled = scrolled, onHeight = onHeight) {
        CnText(
            text = date,
            style = CnType.headerSubtitle,
            color = palette.textSecondary
        )
        CnText(
            text = stringResource(R.string.app_name),
            style = CnType.h1.copy(fontWeight = FontWeight.ExtraBold),
            color = palette.textMain,
            heading = true
        )
    }
}

@Composable
private fun HomeContent(
    state: HomeUiState,
    items: LazyPagingItems<FeedItem>,
    rows: List<FeedRow>,
    actions: HomeActions,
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

        else -> HomeList(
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
private fun HomeList(
    state: HomeUiState,
    items: LazyPagingItems<FeedItem>,
    rows: List<FeedRow>,
    actions: HomeActions,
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
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = headerHeight.dp, bottom = insets.bodyBottom)
    ) {
        rows.forEach { row ->
            when (row) {
                FeedRow.Pills -> item(key = row.key, contentType = "pills") {
                    SourcePillsRow(
                        sources = state.sources,
                        selectedIds = state.selectedIds,
                        onToggle = actions.onToggleSource,
                        onClear = actions.onClearSources
                    )
                }

                is FeedRow.Resume -> item(key = row.key, contentType = "resume") {
                    ResumeRow(
                        entry = row.entry,
                        now = now,
                        onOpen = { actions.onOpenArticle(row.entry.article.id) }
                    )
                }

                FeedRow.AllRead -> item(key = row.key, contentType = "all-read") {
                    AllRead(onShowRead = { actions.onSetHideRead(false) })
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
                            density = state.density
                        )
                    }
                }

                is FeedRow.MoreStories -> item(key = row.key, contentType = "section") {
                    if (row.visible) {
                        CnSectionTitle(
                            text = stringResource(R.string.home_more_stories),
                            modifier = Modifier.padding(horizontal = CnSpacing.containerPadding)
                        )
                    }
                }

                FeedRow.Footer -> item(key = row.key, contentType = "footer") {
                    HomeFooter(
                        loadState = items.loadState,
                        itemCount = items.itemCount,
                        onRetry = items::retry,
                        onLoadOlder = actions.onLoadOlder,
                        archiveLoading = state.archiveLoading,
                        archiveExhausted = state.archiveExhausted
                    )
                }

                FeedRow.Empty -> item(key = row.key) {
                    if (state.noSourcesSelected) {
                        NoSourcesSelected(onShowAll = actions.onClearSources)
                    } else {
                        FeedEmptyState(onRefresh = actions.onRefreshFeed)
                    }
                }
            }
        }
    }
}
