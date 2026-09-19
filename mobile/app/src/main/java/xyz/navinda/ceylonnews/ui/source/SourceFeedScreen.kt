package xyz.navinda.ceylonnews.ui.source

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.collectAsLazyPagingItems
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.data.db.FeedItem
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.components.CnContentColumn
import xyz.navinda.ceylonnews.designsystem.components.CnEmptyState
import xyz.navinda.ceylonnews.designsystem.components.CnIconButton
import xyz.navinda.ceylonnews.designsystem.components.CnText
import xyz.navinda.ceylonnews.designsystem.components.cnHazeSource
import xyz.navinda.ceylonnews.designsystem.icons.PhosphorIcons
import xyz.navinda.ceylonnews.designsystem.tokens.CnSpacing
import xyz.navinda.ceylonnews.designsystem.tokens.CnType
import xyz.navinda.ceylonnews.designsystem.tokens.LocalCnInsets
import xyz.navinda.ceylonnews.ui.common.CardMenuDialog
import xyz.navinda.ceylonnews.ui.common.GlassHeader
import xyz.navinda.ceylonnews.ui.common.LocalPlatformActions
import xyz.navinda.ceylonnews.ui.home.FeaturedCarousel
import xyz.navinda.ceylonnews.ui.home.FeedCard
import xyz.navinda.ceylonnews.ui.home.HomeError
import xyz.navinda.ceylonnews.ui.home.HomeFooter
import xyz.navinda.ceylonnews.ui.home.HomeSkeleton
import xyz.navinda.ceylonnews.ui.home.splitFeedItems

/** The source on screen. The name rides the navigation key from the tapped card. */
data class SourceFeedUiState(val sourceId: String = "", val sourceName: String = "")

/** Everything the source feed can ask the app to do. */
data class SourceFeedActions(
    val onBack: () -> Unit,
    val onOpenArticle: (String) -> Unit,
    val onOpenMenu: (FeedItem) -> Unit,
    val onOpenSource: (String, String) -> Unit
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
    SourceFeedScreen(
        state = SourceFeedUiState(sourceId = sourceId, sourceName = sourceName),
        items = items,
        actions = SourceFeedActions(
            onBack = onBack,
            onOpenArticle = onOpenArticle,
            onOpenMenu = viewModel::openMenu,
            onOpenSource = onOpenSource
        )
    )
    CardMenuDialog(menu = viewModel.menu)
}

@Composable
fun SourceFeedScreen(
    state: SourceFeedUiState,
    items: LazyPagingItems<FeedItem>,
    actions: SourceFeedActions,
    modifier: Modifier = Modifier
) {
    val now = remember { System.currentTimeMillis() }
    val listState = rememberLazyListState()
    var headerHeight by remember { mutableIntStateOf(0) }
    val platform = LocalPlatformActions.current
    val scrolled by remember {
        derivedStateOf {
            listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 10
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        CnContentColumn {
            SourceFeedContent(
                state = state,
                items = items,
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
    actions: SourceFeedActions,
    now: Long,
    listState: androidx.compose.foundation.lazy.LazyListState,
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
            items = items,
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
    items: LazyPagingItems<FeedItem>,
    actions: SourceFeedActions,
    now: Long,
    listState: androidx.compose.foundation.lazy.LazyListState,
    headerHeight: Int,
    onOpenMenu: (FeedItem) -> Unit
) {
    val insets = LocalCnInsets.current
    // The snapshot supplies stable counts and keys while card bodies use the
    // paging accessor so viewport hints can trigger the next page. Paging drops
    // items before layout runs, and reading past the end of a snapshot is unsafe.
    val snapshot = items.itemSnapshotList
    val sections = splitFeedItems(items = snapshot.items, includeCarousel = true)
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
        if (snapshot.size == 0 && items.loadState.refresh !is LoadState.Loading) {
            item(key = "source-empty") {
                SourceEmptyState()
            }
        }
        if (sections.carousel.isNotEmpty()) {
            item(key = "featured-carousel", contentType = "featured") {
                FeaturedCarousel(
                    items = sections.carousel,
                    now = now,
                    onOpenArticle = actions.onOpenArticle,
                    onOpenMenu = onOpenMenu,
                    onOpenSource = actions.onOpenSource,
                    readLabel = readLabel,
                    actionsLabel = actionsLabel,
                    sourceClickLabel = sourceClickLabel
                )
            }
        }
        items(
            count = sections.featured.size,
            key = { index ->
                snapshot.getOrNull(sections.featuredStart + index)?.article?.id
                    ?: "featured-$index"
            },
            contentType = { "featured" }
        ) { index ->
            items[sections.featuredStart + index]?.let { item ->
                FeedCard(
                    index = index,
                    item = item,
                    now = now,
                    onClick = { actions.onOpenArticle(item.article.id) },
                    readLabel = readLabel,
                    actionsLabel = actionsLabel,
                    onLongPress = { onOpenMenu(item) },
                    sourceClickLabel = sourceClickLabel,
                    onOpenSource = actions.onOpenSource
                )
            }
        }
        items(
            count = sections.moreCount,
            key = { offset ->
                snapshot.getOrNull(sections.moreStart + offset)?.article?.id
                    ?: "compact-$offset"
            },
            contentType = { "compact" }
        ) { offset ->
            items[sections.moreStart + offset]?.let { item ->
                FeedCard(
                    index = sections.moreStart + offset,
                    item = item,
                    now = now,
                    onClick = { actions.onOpenArticle(item.article.id) },
                    readLabel = readLabel,
                    actionsLabel = actionsLabel,
                    onLongPress = { onOpenMenu(item) },
                    sourceClickLabel = sourceClickLabel,
                    onOpenSource = actions.onOpenSource
                )
            }
        }
        item(key = "footer") {
            HomeFooter(
                loadState = items.loadState,
                itemCount = items.itemCount,
                onRetry = items::retry
            )
        }
    }
}

/** A source with nothing cached yet. */
@Composable
private fun SourceEmptyState() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = CnSpacing.containerPadding, vertical = CnSpacing.xl),
        contentAlignment = Alignment.Center
    ) {
        CnEmptyState(
            message = stringResource(R.string.source_feed_empty_title),
            icon = PhosphorIcons.newspaperClipping,
            subMessage = stringResource(R.string.source_feed_empty_body)
        )
    }
}
