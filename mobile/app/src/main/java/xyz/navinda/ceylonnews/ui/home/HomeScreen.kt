package xyz.navinda.ceylonnews.ui.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import xyz.navinda.ceylonnews.ui.common.LocalPlatformActions

/** Everything the home screen can ask the app to do. */
data class HomeActions(
    val onToggleSource: (String) -> Unit,
    val onClearSources: () -> Unit,
    val onRefreshSources: () -> Unit,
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
            onRefreshSources = viewModel::refreshSources,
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
    val listState = rememberLazyListState()
    var headerHeight by remember { mutableIntStateOf(0) }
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
        }.collect { (_, firstVisible) ->
            tracker.onSnapshot(items.itemSnapshotList.items.map { it.article }, firstVisible)
            newCount = tracker.count
        }
    }
    LaunchedEffect(newCount) { onNewStories(newCount) }
    val refreshing = remember { mutableStateOf(false) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    LaunchedEffect(items) {
        snapshotFlow { items.loadState.refresh }.collect { refresh ->
            if (refreshing.value && refresh !is LoadState.Loading) {
                delay(400)
                refreshing.value = false
            }
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        CnPullToRefresh(
            refreshing = refreshing.value,
            onRefresh = {
                refreshing.value = true
                platform.haptics.tick()
                actions.onRefreshSources()
                items.refresh()
            },
            modifier = Modifier.cnHazeSource(),
            topOffset = headerHeight.dp
        ) {
            CnContentColumn {
                HomeContent(
                    state = state,
                    items = items,
                    actions = actions,
                    now = now,
                    listState = listState,
                    headerHeight = headerHeight,
                    onOpenMenu = {
                        platform.haptics.tick()
                        actions.onOpenMenu(it)
                    },
                    resume = resume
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
    actions: HomeActions,
    now: Long,
    listState: androidx.compose.foundation.lazy.LazyListState,
    headerHeight: Int,
    onOpenMenu: (FeedItem) -> Unit,
    resume: ResumeEntry? = null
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
            actions = actions,
            now = now,
            listState = listState,
            headerHeight = headerHeight,
            onOpenMenu = onOpenMenu,
            resume = resume
        )
    }
}

@Composable
private fun HomeList(
    state: HomeUiState,
    items: LazyPagingItems<FeedItem>,
    actions: HomeActions,
    now: Long,
    listState: androidx.compose.foundation.lazy.LazyListState,
    headerHeight: Int,
    onOpenMenu: (FeedItem) -> Unit,
    resume: ResumeEntry? = null
) {
    val insets = LocalCnInsets.current
    // The snapshot supplies stable counts and keys while card bodies use the
    // paging accessor so viewport hints can trigger the next page. Paging drops
    // items before layout runs, and reading past the end of a snapshot is unsafe.
    val snapshot = items.itemSnapshotList
    val sections = splitFeedItems(
        items = snapshot.items,
        includeCarousel = state.density == FeedDensity.Comfortable
    )
    val readLabel = stringResource(R.string.home_read)
    val actionsLabel = stringResource(R.string.menu_actions_label)
    val sourceClickLabel = stringResource(R.string.menu_source_label)
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = headerHeight.dp, bottom = insets.bodyBottom)
    ) {
        item(key = "pills") {
            SourcePillsRow(
                sources = state.sources,
                selectedIds = state.selectedIds,
                onToggle = actions.onToggleSource,
                onClear = actions.onClearSources
            )
        }
        resume?.let { entry ->
            item(key = "resume-${entry.article.id}") {
                ResumeRow(
                    entry = entry,
                    now = now,
                    onOpen = { actions.onOpenArticle(entry.article.id) }
                )
            }
        }
        if (snapshot.size == 0 && state.hideRead &&
            items.loadState.refresh !is LoadState.Loading
        ) {
            item(key = "all-read") {
                AllRead(onShowRead = { actions.onSetHideRead(false) })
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
                    onOpenSource = actions.onOpenSource,
                    density = state.density
                )
            }
        }
        item(key = "more-stories") {
            if (sections.moreCount > 0) {
                CnSectionTitle(
                    text = stringResource(R.string.home_more_stories),
                    modifier = Modifier.padding(horizontal = CnSpacing.containerPadding)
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
                    onOpenSource = actions.onOpenSource,
                    density = state.density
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
