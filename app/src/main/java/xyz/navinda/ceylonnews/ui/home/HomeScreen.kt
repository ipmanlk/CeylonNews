package xyz.navinda.ceylonnews.ui.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.collectAsLazyPagingItems
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.data.model.FeedDensity
import xyz.navinda.ceylonnews.data.model.FeedItem
import xyz.navinda.ceylonnews.data.model.ResumeEntry
import xyz.navinda.ceylonnews.designsystem.components.CnContentColumn
import xyz.navinda.ceylonnews.ui.common.CardMenuDialog
import xyz.navinda.ceylonnews.ui.common.Formatters
import xyz.navinda.ceylonnews.ui.common.KeyedScrollRestore
import xyz.navinda.ceylonnews.ui.common.LocalFeedback
import xyz.navinda.ceylonnews.ui.common.LocalPlatformActions
import xyz.navinda.ceylonnews.ui.common.feed.CnPullToRefresh
import xyz.navinda.ceylonnews.ui.common.feed.FeedRow
import xyz.navinda.ceylonnews.ui.common.feed.FeedScrollReporter
import xyz.navinda.ceylonnews.ui.common.feed.FeedSessionUi
import xyz.navinda.ceylonnews.ui.common.feed.homeFeedRows
import xyz.navinda.ceylonnews.ui.common.feed.rememberReleaseHeld
import xyz.navinda.ceylonnews.ui.common.feed.snapshotRows
import xyz.navinda.ceylonnews.ui.common.rememberRelativeNow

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
    val feedback = LocalFeedback.current
    val refreshFailedMessage = stringResource(R.string.feed_refresh_failed)
    LaunchedEffect(state.refreshFailed) {
        if (state.refreshFailed) {
            feedback.showToast(refreshFailedMessage)
            viewModel.consumeRefreshFailure()
        }
    }
    HomeScreen(
        state = state,
        items = items,
        refreshProgress = viewModel.progress,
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
        onNewStories = onNewStories,
        resolvePosition = viewModel::positionOf
    )
    CardMenuDialog(menu = viewModel.menu)
}

@Composable
fun HomeScreen(
    state: HomeUiState,
    items: LazyPagingItems<FeedItem>,
    actions: HomeActions,
    modifier: Modifier = Modifier,
    session: FeedSessionUi? = null,
    refreshProgress: StateFlow<Float>? = null,
    scrollTick: Int = 0,
    onNewStories: (Int) -> Unit = {},
    resume: ResumeEntry? = null,
    resolvePosition: suspend (String) -> Int? = { null }
) {
    val now = rememberRelativeNow()
    // Held with a plain remember: the keyed scroll restore below owns
    // surviving dispose, and the built-in index saver would clamp against the
    // briefly empty reload and land the list somewhere wrong.
    val listState = remember { LazyListState() }
    // Kept at the screen level: the feed can briefly swap its list while a
    // filter reloads, and the horizontal pill row must not jump back to the
    // first source when that happens.
    val pillListState = rememberLazyListState()
    var hasLoaded by remember { mutableStateOf(false) }
    LaunchedEffect(items.itemCount) {
        if (items.itemCount > 0) hasLoaded = true
    }
    val feedItems = remember(items.itemSnapshotList, items.itemCount) {
        List(items.itemCount) { index -> items.peek(index) }
    }
    val showAllRead = state.hasReadStories && feedItems.isEmpty() && state.hideRead &&
        items.loadState.refresh !is LoadState.Loading
    val includeCarousel = state.density == FeedDensity.Comfortable
    val visibleResume = resumeForFilter(resume, state.feedSourceIds)
    // Rows keep their identity while the paging snapshot, resume card and
    // density stay put, so scrolling does not rebuild the list or hand the
    // carousel a new stories list.
    val rows = remember(feedItems, visibleResume, showAllRead, includeCarousel) {
        homeFeedRows(
            items = feedItems,
            resume = visibleResume,
            showAllRead = showAllRead,
            includeCarousel = includeCarousel
        )
    }
    val rowKeys = remember(rows) { rows.map(FeedRow::key) }
    val rowIndex = remember(rowKeys) { rowKeys.withIndex().associate { it.value to it.index } }
    val rowForSnapshot = remember(rows) { snapshotRows(rows) }
    var headerHeight by rememberSaveable { mutableIntStateOf(0) }
    KeyedScrollRestore(
        listState = listState,
        indexOfKey = { key -> rowIndex[key] ?: -1 },
        contentSettled = {
            items.loadState.refresh is LoadState.NotLoading && items.itemCount > 0 &&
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
    LaunchedEffect(scrollTick) {
        if (scrollTick > 0) listState.animateScrollToItem(0)
    }
    val scrolled by remember {
        derivedStateOf {
            listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 10
        }
    }
    session?.let { FeedScrollReporter(it, listState, rows, items) }
    val tracker = remember { NewStoriesTracker() }
    var insertedCount by remember { mutableIntStateOf(0) }
    LaunchedEffect(items, listState, session == null) {
        // A session holds new stories back and counts them itself.
        if (session != null) return@LaunchedEffect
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
            insertedCount = tracker.count
        }
    }
    val newCount = session?.state?.newStoriesCount ?: insertedCount
    LaunchedEffect(newCount) { onNewStories(newCount) }
    val releaseHeld = session?.let {
        rememberReleaseHeld(it, listState, feedItems.firstOrNull()?.article?.id)
    }
    val scope = androidx.compose.runtime.rememberCoroutineScope()

    Box(modifier = modifier.fillMaxSize()) {
        HomeRefreshSurface(
            refreshing = state.refreshing,
            progress = refreshProgress,
            onRefresh = {
                platform.haptics.tick()
                actions.onRefreshFeed()
                if (session == null) items.refresh()
            },
            topOffset = headerHeight.dp
        ) {
            CnContentColumn {
                HomeContent(
                    state = state,
                    items = items,
                    rows = rows,
                    actions = actions,
                    session = session,
                    now = now,
                    listState = listState,
                    pillListState = pillListState,
                    hasLoaded = hasLoaded,
                    headerHeight = headerHeight,
                    resume = visibleResume,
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
                    insertedCount = 0
                    releaseHeld?.invoke()
                    scope.launch { listState.animateScrollToItem(0) }
                },
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = headerHeight.dp + 12.dp)
            )
        }
    }
}

/** Collects the refresh fraction below the feed so progress never rebuilds it. */
@Composable
private fun HomeRefreshSurface(
    refreshing: Boolean,
    progress: StateFlow<Float>?,
    onRefresh: () -> Unit,
    topOffset: androidx.compose.ui.unit.Dp,
    content: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit
) {
    val fallback = remember { MutableStateFlow(0f) }
    val value by (progress ?: fallback).collectAsStateWithLifecycle()
    CnPullToRefresh(
        refreshing = refreshing,
        refreshProgress = value,
        onRefresh = onRefresh,
        modifier = Modifier,
        topOffset = topOffset,
        content = content
    )
}
