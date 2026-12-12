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
import xyz.navinda.ceylonnews.data.model.CardRecipe
import xyz.navinda.ceylonnews.data.model.FeedItem
import xyz.navinda.ceylonnews.designsystem.components.CnSectionTitle
import xyz.navinda.ceylonnews.designsystem.tokens.CnSpacing
import xyz.navinda.ceylonnews.designsystem.tokens.LocalCnInsets
import xyz.navinda.ceylonnews.ui.common.at
import xyz.navinda.ceylonnews.ui.common.feed.FeaturedCarousel
import xyz.navinda.ceylonnews.ui.common.feed.FeedCard
import xyz.navinda.ceylonnews.ui.common.feed.FeedEmptyState
import xyz.navinda.ceylonnews.ui.common.feed.FeedPlaceholderCard
import xyz.navinda.ceylonnews.ui.common.feed.FeedRow
import xyz.navinda.ceylonnews.ui.common.feed.HomeError
import xyz.navinda.ceylonnews.ui.common.feed.HomeFooter
import xyz.navinda.ceylonnews.ui.common.feed.HomeSkeleton
import xyz.navinda.ceylonnews.ui.common.feed.NoStoriesFromSources
import xyz.navinda.ceylonnews.ui.common.feed.SourcePillsRow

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
    onOpenMenu: (FeedItem) -> Unit
) {
    val refresh = items.loadState.refresh
    when {
        refresh is LoadState.Loading && items.itemCount == 0 && !hasLoaded ->
            HomeSkeleton(modifier = Modifier.padding(top = headerHeight.dp))

        state.syncing && items.itemCount == 0 && !hasLoaded ->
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
                        onClear = actions.onClearSources,
                        state = pillListState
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
                            density = state.density,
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
                            density = state.density,
                            recipeOverride = if (row.featured) {
                                CardRecipe.Standard
                            } else {
                                CardRecipe.Compact
                            }
                        )
                    } ?: FeedPlaceholderCard(featured = row.featured)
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
                        archiveExhausted = state.archiveExhausted,
                        autoLoadOlder = true
                    )
                }

                FeedRow.Empty -> item(key = row.key) {
                    if (state.selectedIds.isNotEmpty() &&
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
}
