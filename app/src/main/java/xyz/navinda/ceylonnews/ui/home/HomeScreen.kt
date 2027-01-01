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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import xyz.navinda.ceylonnews.data.model.FeedDensity
import xyz.navinda.ceylonnews.data.model.FeedItem
import xyz.navinda.ceylonnews.data.model.ResumeEntry
import xyz.navinda.ceylonnews.data.settings.RecommendedSources
import xyz.navinda.ceylonnews.data.settings.SourceChoice
import xyz.navinda.ceylonnews.designsystem.components.CnContentColumn
import xyz.navinda.ceylonnews.ui.common.Formatters
import xyz.navinda.ceylonnews.ui.common.KeyedScrollRestore
import xyz.navinda.ceylonnews.ui.common.LocalPlatformActions
import xyz.navinda.ceylonnews.ui.common.OnScrollRequest
import xyz.navinda.ceylonnews.ui.common.SourceSelectionDialog
import xyz.navinda.ceylonnews.ui.common.feed.CnPullToRefresh
import xyz.navinda.ceylonnews.ui.common.feed.FeedRow
import xyz.navinda.ceylonnews.ui.common.feed.FeedScrollReporter
import xyz.navinda.ceylonnews.ui.common.feed.FeedSessionUi
import xyz.navinda.ceylonnews.ui.common.feed.NewStoriesPill
import xyz.navinda.ceylonnews.ui.common.feed.homeFeedRows
import xyz.navinda.ceylonnews.ui.common.feed.rememberReleaseHeld
import xyz.navinda.ceylonnews.ui.common.feed.snapshotRows
import xyz.navinda.ceylonnews.ui.common.rememberRelativeNow

/** Everything the home screen can ask the app to do. */
data class HomeActions(
    val onToggleSource: (String) -> Unit,
    val onClearSources: () -> Unit,
    val onRefreshFeed: () -> Unit,
    val onOpenArticle: (String) -> Unit,
    val onSetHideRead: (Boolean) -> Unit,
    val onOpenMenu: (FeedItem) -> Unit,
    val onOpenSource: (String, String) -> Unit,
    val onSaveSourceChoice: (SourceChoice) -> Unit = {}
)

@Composable
fun HomeScreen(
    state: HomeUiState,
    items: LazyPagingItems<FeedItem>,
    actions: HomeActions,
    session: FeedSessionUi,
    modifier: Modifier = Modifier,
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
    var choosingSources by remember { mutableStateOf(false) }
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
        },
        resetTick = session.state.releaseTick
    )
    val platform = LocalPlatformActions.current
    val scrolled by remember {
        derivedStateOf {
            listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 10
        }
    }
    FeedScrollReporter(session, listState, rows, items)
    val newCount = session.state.newStoriesCount
    LaunchedEffect(newCount) { onNewStories(newCount) }
    val releaseHeld = rememberReleaseHeld(session, listState)
    OnScrollRequest(scrollTick) {
        if (session.state.heldCount > 0) {
            releaseHeld()
        } else {
            listState.animateScrollToItem(0)
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        HomeRefreshSurface(
            refreshing = state.refreshing,
            progress = refreshProgress,
            onRefresh = {
                platform.haptics.tick()
                actions.onRefreshFeed()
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
                    },
                    onMoreSources = { choosingSources = true }
                )
            }
        }
        HomeHeader(
            scrolled = scrolled,
            date = Formatters.headerDate(now),
            checking = state.syncing && session.state.totalVisible > 0 &&
                !state.refreshing && !session.state.savedMode,
            loading = state.syncing && session.state.totalVisible == 0,
            onHeight = { headerHeight = it }
        )
        if (newCount > 0) {
            NewStoriesPill(
                count = newCount,
                onClick = {
                    platform.haptics.tick()
                    releaseHeld()
                },
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = headerHeight.dp + 12.dp)
            )
        }
    }
    if (choosingSources) {
        SourceSelectionDialog(
            sources = state.allSources,
            choice = state.sourceChoice,
            recommendedIds = RecommendedSources.idsFor(state.language.code),
            outages = state.outages,
            onSave = actions.onSaveSourceChoice,
            onDismiss = { choosingSources = false }
        )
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
