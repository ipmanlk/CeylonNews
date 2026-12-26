package xyz.navinda.ceylonnews.ui.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.data.model.FeedDensity
import xyz.navinda.ceylonnews.data.model.FeedItem
import xyz.navinda.ceylonnews.data.model.ResumeEntry
import xyz.navinda.ceylonnews.designsystem.tokens.LocalCnInsets
import xyz.navinda.ceylonnews.ui.common.at
import xyz.navinda.ceylonnews.ui.common.feed.FeedEmptyState
import xyz.navinda.ceylonnews.ui.common.feed.FeedFirstLoad
import xyz.navinda.ceylonnews.ui.common.feed.FeedFooter
import xyz.navinda.ceylonnews.ui.common.feed.FeedGapDivider
import xyz.navinda.ceylonnews.ui.common.feed.FeedLoadProblem
import xyz.navinda.ceylonnews.ui.common.feed.FeedRow
import xyz.navinda.ceylonnews.ui.common.feed.FeedSessionUi
import xyz.navinda.ceylonnews.ui.common.feed.HomeError
import xyz.navinda.ceylonnews.ui.common.feed.HomeSectionHeading
import xyz.navinda.ceylonnews.ui.common.feed.HomeSkeleton
import xyz.navinda.ceylonnews.ui.common.feed.HomeTopStories
import xyz.navinda.ceylonnews.ui.common.feed.LatestStory
import xyz.navinda.ceylonnews.ui.common.feed.LatestStoryPlaceholder
import xyz.navinda.ceylonnews.ui.common.feed.NoStoriesFromSources
import xyz.navinda.ceylonnews.ui.common.feed.SourceTabsRow
import xyz.navinda.ceylonnews.ui.common.feed.hasLoadProblem

@Composable
internal fun HomeContent(
    state: HomeUiState,
    items: LazyPagingItems<FeedItem>,
    rows: List<FeedRow>,
    actions: HomeActions,
    now: Long,
    listState: LazyListState,
    pillListState: LazyListState,
    hasLoaded: Boolean,
    headerHeight: Int,
    resume: ResumeEntry? = null,
    session: FeedSessionUi? = null,
    onOpenMenu: (FeedItem) -> Unit
) {
    val refresh = items.loadState.refresh
    val waitingForFirstPage = items.itemCount == 0 && !hasLoaded &&
        if (session != null) {
            session.state.firstLoad != FeedFirstLoad.EMPTY && refresh !is LoadState.Error
        } else {
            refresh is LoadState.Loading ||
                (refresh is LoadState.NotLoading && !refresh.endOfPaginationReached) ||
                state.syncing
        }
    when {
        waitingForFirstPage ->
            HomeSkeleton(modifier = Modifier.padding(top = headerHeight.dp))

        refresh is LoadState.Error && items.itemCount == 0 && !hasLoaded ->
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
            pillListState = pillListState,
            headerHeight = headerHeight,
            resume = resume,
            session = session,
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
    pillListState: LazyListState,
    headerHeight: Int,
    resume: ResumeEntry?,
    session: FeedSessionUi?,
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
            contentType = { index -> rowContentType(rows[index]) }
        ) { index ->
            when (val row = rows[index]) {
                FeedRow.Pills -> SourceTabsRow(
                    sources = state.sources,
                    selectedIds = state.selectedIds,
                    onToggle = actions.onToggleSource,
                    onClear = actions.onClearSources,
                    state = pillListState
                )

                is FeedRow.Resume -> ResumeStrip(
                    entry = row.entry,
                    onOpen = { actions.onOpenArticle(row.entry.article.id) }
                )

                FeedRow.AllRead -> AllRead(onShowRead = { actions.onSetHideRead(false) })

                is FeedRow.Carousel -> HomeTopStories(
                    items = row.stories,
                    now = now,
                    readLabel = readLabel,
                    actionsLabel = actionsLabel,
                    sourceClickLabel = sourceClickLabel,
                    onOpenArticle = actions.onOpenArticle,
                    onOpenMenu = onOpenMenu,
                    onOpenSource = actions.onOpenSource,
                    resume = resume
                )

                is FeedRow.Story -> items.at(row.snapshotIndex)?.let { item ->
                    if (row.snapshotIndex == session?.state?.dividerPosition) FeedGapDivider()
                    LatestStory(
                        item = item,
                        now = now,
                        readLabel = readLabel,
                        actionsLabel = actionsLabel,
                        sourceClickLabel = sourceClickLabel,
                        dense = state.density == FeedDensity.Compact,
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
                        dense = state.density == FeedDensity.Compact,
                        onOpen = { actions.onOpenArticle(item.article.id) },
                        onLongPress = { onOpenMenu(item) },
                        onOpenSource = actions.onOpenSource
                    )
                } ?: LatestStoryPlaceholder(dense = state.density == FeedDensity.Compact)

                is FeedRow.MoreStories -> if (row.visible) {
                    HomeSectionHeading(text = stringResource(R.string.home_latest))
                }

                FeedRow.Footer -> FeedFooter(
                    items = items,
                    session = session,
                    onLoadOlder = actions.onLoadOlder,
                    archiveLoading = state.archiveLoading,
                    archiveExhausted = state.archiveExhausted
                )

                FeedRow.Empty -> if (session != null && session.state.hasLoadProblem()) {
                    FeedLoadProblem(session.state, onRetry = actions.onRefreshFeed)
                } else if (state.selectedIds.isNotEmpty() &&
                    items.loadState.refresh is LoadState.NotLoading
                ) {
                    NoStoriesFromSources(onShowAll = actions.onClearSources)
                } else {
                    FeedEmptyState(onRefresh = actions.onRefreshFeed)
                }
            }
        }
    }
}

private fun rowContentType(row: FeedRow): String = when (row) {
    FeedRow.Pills -> "pills"
    is FeedRow.Resume -> "resume"
    FeedRow.AllRead -> "all-read"
    is FeedRow.Carousel -> "top-stories"
    is FeedRow.Story -> "latest"
    is FeedRow.Placeholder -> "latest-placeholder"
    is FeedRow.MoreStories -> "section"
    FeedRow.Footer -> "footer"
    FeedRow.Empty -> "empty"
}
