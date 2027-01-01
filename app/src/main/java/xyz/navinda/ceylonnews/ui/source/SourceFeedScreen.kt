package xyz.navinda.ceylonnews.ui.source

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.data.health.SourceOutage
import xyz.navinda.ceylonnews.data.model.FeedItem
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.components.CnContentColumn
import xyz.navinda.ceylonnews.designsystem.components.CnText
import xyz.navinda.ceylonnews.designsystem.tokens.CnType
import xyz.navinda.ceylonnews.designsystem.tokens.LocalCnInsets
import xyz.navinda.ceylonnews.ingest.timeline.NetworkState
import xyz.navinda.ceylonnews.ui.common.KeyedScrollRestore
import xyz.navinda.ceylonnews.ui.common.LocalPlatformActions
import xyz.navinda.ceylonnews.ui.common.at
import xyz.navinda.ceylonnews.ui.common.feed.CnPullToRefresh
import xyz.navinda.ceylonnews.ui.common.feed.FeedEmptyState
import xyz.navinda.ceylonnews.ui.common.feed.FeedFirstLoad
import xyz.navinda.ceylonnews.ui.common.feed.FeedFooter
import xyz.navinda.ceylonnews.ui.common.feed.FeedGapDivider
import xyz.navinda.ceylonnews.ui.common.feed.FeedLoadProblem
import xyz.navinda.ceylonnews.ui.common.feed.FeedRow
import xyz.navinda.ceylonnews.ui.common.feed.FeedScrollReporter
import xyz.navinda.ceylonnews.ui.common.feed.FeedSessionUi
import xyz.navinda.ceylonnews.ui.common.feed.HomeError
import xyz.navinda.ceylonnews.ui.common.feed.HomeSkeleton
import xyz.navinda.ceylonnews.ui.common.feed.HomeTopStories
import xyz.navinda.ceylonnews.ui.common.feed.LatestStory
import xyz.navinda.ceylonnews.ui.common.feed.LatestStoryPlaceholder
import xyz.navinda.ceylonnews.ui.common.feed.NewStoriesPill
import xyz.navinda.ceylonnews.ui.common.feed.hasLoadProblem
import xyz.navinda.ceylonnews.ui.common.feed.rememberReleaseHeld
import xyz.navinda.ceylonnews.ui.common.feed.snapshotRows
import xyz.navinda.ceylonnews.ui.common.feed.sourceFeedRows
import xyz.navinda.ceylonnews.ui.common.rememberRelativeNow
import xyz.navinda.ceylonnews.ui.common.sourceOutageText

/** The source on screen. The name rides the navigation key from the tapped card. */
data class SourceFeedUiState(
    val sourceId: String = "",
    val sourceName: String = "",
    val refreshing: Boolean = false,
    val archiveLoading: Boolean = false,
    val archiveExhausted: Boolean = false,
    val outage: SourceOutage? = null,
    val networkOnline: Boolean = true
)

/** Everything the source feed can ask the app to do. */
data class SourceFeedActions(
    val onBack: () -> Unit,
    val onOpenArticle: (String) -> Unit,
    val onOpenMenu: (FeedItem) -> Unit,
    val onOpenSource: (String, String) -> Unit,
    val onRefresh: () -> Unit
)

@Composable
fun SourceFeedScreen(
    state: SourceFeedUiState,
    items: LazyPagingItems<FeedItem>,
    actions: SourceFeedActions,
    session: FeedSessionUi,
    modifier: Modifier = Modifier,
    resolvePosition: suspend (String) -> Int? = { null }
) {
    val now = rememberRelativeNow()
    // Held with a plain remember: the keyed scroll restore below owns
    // surviving dispose, and the built-in index saver would clamp against the
    // briefly empty reload and land the list somewhere wrong.
    val listState = remember { LazyListState() }
    val feedItems = remember(items.itemSnapshotList, items.itemCount) {
        List(items.itemCount) { index -> items.peek(index) }
    }
    val showEmpty = feedItems.isEmpty() && items.loadState.refresh !is LoadState.Loading
    val showOutage = shouldShowSourceOutage(state)
    val rows = remember(feedItems, showEmpty, showOutage) {
        sourceFeedRows(items = feedItems, showEmpty = showEmpty).let { sourceRows ->
            if (showOutage) {
                sourceRows.toMutableList().apply {
                    add(0, FeedRow.Outage)
                }
            } else {
                sourceRows
            }
        }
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
    val releaseHeld = rememberReleaseHeld(session, listState)

    Box(modifier = modifier.fillMaxSize()) {
        CnPullToRefresh(
            refreshing = state.refreshing,
            onRefresh = {
                platform.haptics.tick()
                actions.onRefresh()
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
                    session = session,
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
        val heldCount = session.state.newStoriesCount
        if (heldCount > 0) {
            NewStoriesPill(
                count = heldCount,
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
}

internal fun shouldShowSourceOutage(state: SourceFeedUiState): Boolean =
    state.outage != null && state.networkOnline

@Composable
private fun SourceFeedContent(
    state: SourceFeedUiState,
    items: LazyPagingItems<FeedItem>,
    rows: List<FeedRow>,
    actions: SourceFeedActions,
    session: FeedSessionUi,
    now: Long,
    listState: LazyListState,
    headerHeight: Int,
    onOpenMenu: (FeedItem) -> Unit
) {
    val refresh = items.loadState.refresh
    when {
        items.itemCount == 0 && refresh !is LoadState.Error &&
            (
                refresh is LoadState.Loading ||
                    session.state.firstLoad != FeedFirstLoad.EMPTY
                ) ->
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
            session = session,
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
    session: FeedSessionUi,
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
        items(
            count = rows.size,
            key = { index -> rows[index].key },
            contentType = { index -> sourceRowContentType(rows[index]) }
        ) { index ->
            when (val row = rows[index]) {
                FeedRow.Empty -> if (session.state.hasLoadProblem()) {
                    FeedLoadProblem(session.state, onRetry = actions.onRefresh)
                } else {
                    FeedEmptyState(isSourceFeed = true, onRefresh = actions.onRefresh)
                }

                FeedRow.Outage -> state.outage?.let { outage ->
                    CnText(
                        text = sourceOutageText(outage, now),
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                        color = LocalCnColors.current.textSecondary,
                        style = CnType.textSm
                    )
                }

                is FeedRow.Carousel -> HomeTopStories(
                    items = row.stories,
                    now = now,
                    readLabel = readLabel,
                    actionsLabel = actionsLabel,
                    sourceClickLabel = sourceClickLabel,
                    onOpenArticle = actions.onOpenArticle,
                    onOpenMenu = onOpenMenu,
                    onOpenSource = actions.onOpenSource
                )

                is FeedRow.Story -> items.at(row.snapshotIndex)?.let { item ->
                    if (row.snapshotIndex == session.state.dividerPosition) FeedGapDivider()
                    LatestStory(
                        item = item,
                        now = now,
                        readLabel = readLabel,
                        actionsLabel = actionsLabel,
                        sourceClickLabel = sourceClickLabel,
                        dense = false,
                        onOpen = { actions.onOpenArticle(item.article.id) },
                        onLongPress = { onOpenMenu(item) },
                        onOpenSource = actions.onOpenSource
                    )
                }

                is FeedRow.Placeholder -> items.at(row.snapshotIndex)?.let { item ->
                    LatestStory(
                        item = item,
                        now = now,
                        readLabel = readLabel,
                        actionsLabel = actionsLabel,
                        sourceClickLabel = sourceClickLabel,
                        dense = false,
                        onOpen = { actions.onOpenArticle(item.article.id) },
                        onLongPress = { onOpenMenu(item) },
                        onOpenSource = actions.onOpenSource
                    )
                } ?: LatestStoryPlaceholder(dense = false)

                FeedRow.Footer -> FeedFooter(items = items, session = session)

                FeedRow.Pills, FeedRow.AllRead, is FeedRow.Resume, is FeedRow.MoreStories -> Unit
            }
        }
    }
}

private fun sourceRowContentType(row: FeedRow): String = when (row) {
    FeedRow.Pills -> "pills"
    is FeedRow.Resume -> "resume"
    FeedRow.AllRead -> "all-read"
    is FeedRow.Carousel -> "top-stories"
    is FeedRow.Story -> "latest"
    is FeedRow.Placeholder -> "latest-placeholder"
    is FeedRow.MoreStories -> "section"
    FeedRow.Footer -> "footer"
    FeedRow.Empty -> "empty"
    FeedRow.Outage -> "outage"
}
