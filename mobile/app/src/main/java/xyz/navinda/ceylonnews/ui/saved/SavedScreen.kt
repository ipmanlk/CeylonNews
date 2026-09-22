package xyz.navinda.ceylonnews.ui.saved

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.collectAsLazyPagingItems
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.data.db.entity.FolderEntity
import xyz.navinda.ceylonnews.data.db.entity.SavedEntity
import xyz.navinda.ceylonnews.data.model.SavedSort
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.components.CnCardCompact
import xyz.navinda.ceylonnews.designsystem.components.CnContentColumn
import xyz.navinda.ceylonnews.designsystem.components.CnEmptyState
import xyz.navinda.ceylonnews.designsystem.components.CnIconButton
import xyz.navinda.ceylonnews.designsystem.components.CnSearchBox
import xyz.navinda.ceylonnews.designsystem.components.CnText
import xyz.navinda.ceylonnews.designsystem.components.cnClickable
import xyz.navinda.ceylonnews.designsystem.components.cnHazeSource
import xyz.navinda.ceylonnews.designsystem.icons.PhosphorIcons
import xyz.navinda.ceylonnews.designsystem.tokens.CnShadows
import xyz.navinda.ceylonnews.designsystem.tokens.CnShape
import xyz.navinda.ceylonnews.designsystem.tokens.CnSpacing
import xyz.navinda.ceylonnews.designsystem.tokens.CnType
import xyz.navinda.ceylonnews.designsystem.tokens.LocalCnInsets
import xyz.navinda.ceylonnews.designsystem.tokens.cnShadow
import xyz.navinda.ceylonnews.ui.common.ArticleImage
import xyz.navinda.ceylonnews.ui.common.CardMenuDialog
import xyz.navinda.ceylonnews.ui.common.Formatters
import xyz.navinda.ceylonnews.ui.common.GlassHeader
import xyz.navinda.ceylonnews.ui.common.KeyedScrollRestore
import xyz.navinda.ceylonnews.ui.common.LocalPlatformActions
import xyz.navinda.ceylonnews.ui.common.at

/** Everything the saved screen can ask the app to do. */
data class SavedActions(
    val onOpenArticle: (String) -> Unit,
    val onUnsave: (String) -> Unit,
    val onBrowseArticles: () -> Unit,
    val onOpenMenu: (SavedEntity) -> Unit,
    val onToggleSelect: (String) -> Unit = {},
    val onSelectAll: (List<String>) -> Unit = {},
    val onClearSelection: () -> Unit = {},
    val onRemoveSelected: () -> Unit = {},
    val onMoveSelected: (String?) -> Unit = {},
    val onSelectFolder: (String?) -> Unit = {},
    val onCreateFolder: (String) -> Unit = {},
    val onDeleteFolder: (FolderEntity) -> Unit = {}
)

@Composable
fun SavedRoute(
    onOpenArticle: (String) -> Unit,
    onBrowseArticles: () -> Unit,
    scrollTick: Int = 0,
    viewModel: SavedViewModel = hiltViewModel()
) {
    val items = viewModel.filtered.collectAsLazyPagingItems()
    val removing by viewModel.removing.collectAsStateWithLifecycle()
    val pending by viewModel.pendingRemoval.collectAsStateWithLifecycle()
    val query by viewModel.searchQuery.collectAsStateWithLifecycle()
    val folders by viewModel.folders.collectAsStateWithLifecycle()
    val activeFolder by viewModel.activeFolder.collectAsStateWithLifecycle()
    val selection by viewModel.selection.collectAsStateWithLifecycle()
    val platformActions = LocalPlatformActions.current
    SavedScreen(
        items = items,
        removing = removing,
        actions = SavedActions(
            onOpenArticle = onOpenArticle,
            onUnsave = viewModel::unsave,
            onBrowseArticles = onBrowseArticles,
            onOpenMenu = {
                platformActions.haptics.tick()
                viewModel.openMenu(it)
            },
            onToggleSelect = viewModel::toggleSelection,
            onSelectAll = viewModel::selectAll,
            onClearSelection = viewModel::clearSelection,
            onRemoveSelected = viewModel::removeSelected,
            onMoveSelected = viewModel::moveSelected,
            onSelectFolder = viewModel::selectFolder,
            onCreateFolder = viewModel::createFolder,
            onDeleteFolder = { viewModel.deleteFolder(it.folderId) }
        ),
        scrollTick = scrollTick,
        query = query,
        onQueryChange = viewModel::setQuery,
        onClearQuery = viewModel::clearQuery,
        pendingUndoCount = pending.size,
        onUndo = viewModel::undoUnsave,
        sort = viewModel.savedSort.collectAsStateWithLifecycle().value,
        onSortChange = viewModel::setSort,
        folders = folders,
        activeFolderId = activeFolder,
        selection = selection
    )
    CardMenuDialog(menu = viewModel.menu)
}

@Composable
fun SavedScreen(
    items: LazyPagingItems<SavedEntity>,
    removing: Set<String>,
    actions: SavedActions,
    modifier: Modifier = Modifier,
    scrollTick: Int = 0,
    query: String = "",
    onQueryChange: (String) -> Unit = {},
    onClearQuery: () -> Unit = {},
    pendingUndoCount: Int = 0,
    onUndo: () -> Unit = {},
    sort: SavedSort = SavedSort.NewestSaved,
    onSortChange: (SavedSort) -> Unit = {},
    folders: List<FolderEntity> = emptyList(),
    activeFolderId: String? = null,
    selection: Set<String> = emptySet()
) {
    val now = remember { System.currentTimeMillis() }
    val insets = LocalCnInsets.current
    var headerHeight by remember { mutableIntStateOf(0) }
    var sortOpen by remember { mutableStateOf(false) }
    var newFolderOpen by remember { mutableStateOf(false) }
    var moveOpen by remember { mutableStateOf(false) }
    val selecting = selection.isNotEmpty()
    // Held with a plain remember: the keyed scroll restore below owns
    // surviving dispose, and the built-in index saver would clamp against the
    // briefly empty reload and land the list somewhere wrong.
    val listState = remember { LazyListState() }
    KeyedScrollRestore(
        listState = listState,
        indexOfKey = { key -> savedRowFor(items, key) },
        contentSettled = {
            items.loadState.refresh is LoadState.NotLoading && items.itemCount > 0
        }
    )
    LaunchedEffect(scrollTick) {
        if (scrollTick > 0) listState.animateScrollToItem(0)
    }
    Box(modifier = modifier.fillMaxSize()) {
        CnContentColumn {
            if (items.itemCount == 0 && items.loadState.refresh !is LoadState.Loading) {
                if (query.isBlank()) {
                    SavedEmptyState(
                        onBrowse = actions.onBrowseArticles,
                        modifier = Modifier.padding(top = headerHeight.dp)
                    )
                } else {
                    SavedNoMatchState(
                        onClear = onClearQuery,
                        modifier = Modifier.padding(top = headerHeight.dp)
                    )
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .cnHazeSource(),
                    contentPadding = PaddingValues(
                        top = headerHeight.dp + CnSpacing.md,
                        bottom = insets.bodyBottom
                    )
                ) {
                    item(key = "saved-search") {
                        CnSearchBox(
                            value = query,
                            onValueChange = onQueryChange,
                            placeholder = stringResource(R.string.saved_search_placeholder),
                            label = stringResource(R.string.saved_search_label),
                            onClear = onClearQuery,
                            modifier = Modifier.padding(
                                horizontal = CnSpacing.containerPadding,
                                vertical = CnSpacing.sm
                            )
                        )
                    }
                    item(key = "saved-sort") {
                        SortRow(
                            sort = sort,
                            onClick = { sortOpen = true }
                        )
                    }
                    item(key = "saved-folders") {
                        FolderRow(
                            folders = folders,
                            activeFolderId = activeFolderId,
                            onSelect = actions.onSelectFolder,
                            onNewFolder = { newFolderOpen = true },
                            onDeleteFolder = actions.onDeleteFolder
                        )
                    }
                    items(
                        count = items.itemCount,
                        key = { index -> items.peek(index)?.articleId ?: "saved-$index" },
                        contentType = { "saved" }
                    ) { index ->
                        items.at(index)?.let { saved ->
                            val selected = saved.articleId in selection
                            AnimatedVisibility(
                                visible = saved.articleId !in removing,
                                exit = fadeOut(tween(200)) +
                                    slideOutHorizontally(tween(200)) { width -> -width }
                            ) {
                                SavedCard(
                                    saved = saved,
                                    now = now,
                                    onOpen = {
                                        if (selecting) {
                                            actions.onToggleSelect(saved.articleId)
                                        } else {
                                            actions.onOpenArticle(saved.articleId)
                                        }
                                    },
                                    onUnsave = { actions.onUnsave(saved.articleId) },
                                    actionsLabel = stringResource(R.string.menu_actions_label),
                                    onLongPress = { actions.onToggleSelect(saved.articleId) },
                                    selected = selected
                                )
                            }
                        }
                    }
                }
            }
        }
        GlassHeader(onHeight = { headerHeight = it }) {
            CnText(
                text = stringResource(R.string.saved_title),
                style = CnType.h1,
                color = LocalCnColors.current.textMain,
                heading = true
            )
        }
        if (pendingUndoCount > 0) {
            UndoBar(
                onUndo = onUndo,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = insets.bodyBottom)
            )
        }
        if (selecting) {
            SelectionBar(
                count = selection.size,
                onClose = actions.onClearSelection,
                onSelectAll = {
                    actions.onSelectAll(items.itemSnapshotList.items.map { it.articleId })
                },
                onMove = { moveOpen = true },
                onRemove = actions.onRemoveSelected,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(
                        horizontal = CnSpacing.containerPadding,
                        vertical = insets.bodyBottom
                    )
            )
        }
        if (sortOpen) {
            SortDialog(
                current = sort,
                onSelect = {
                    onSortChange(it)
                    sortOpen = false
                },
                onDismiss = { sortOpen = false }
            )
        }
        if (newFolderOpen) {
            NewFolderDialog(
                onCreate = actions.onCreateFolder,
                onDismiss = { newFolderOpen = false }
            )
        }
        if (moveOpen) {
            MoveDialog(
                folders = folders,
                onMove = actions.onMoveSelected,
                onDismiss = { moveOpen = false }
            )
        }
    }
}

/**
 * The lazy row of a saved key: the search, sort and folder rows sit above the
 * saved cards, so the paging index shifts by [HEADER_ROWS].
 */
private fun savedRowFor(items: LazyPagingItems<SavedEntity>, key: String): Int {
    for (index in 0 until items.itemCount) {
        if (items.peek(index)?.articleId == key) return HEADER_ROWS + index
    }
    return -1
}

/** The rows composed above the saved cards. */
private const val HEADER_ROWS = 3

@Composable
private fun SavedCard(
    saved: SavedEntity,
    now: Long,
    onOpen: () -> Unit,
    onUnsave: () -> Unit,
    actionsLabel: String = "Show actions",
    onLongPress: (() -> Unit)? = null,
    selected: Boolean = false
) {
    val palette = LocalCnColors.current
    val recency = Formatters.relativeTime(saved.ingestedAt, now)
    val savedAgo = Formatters.relativeTime(saved.savedAt, now)
    CnCardCompact(
        title = saved.title,
        meta = "${saved.sourceName} • $recency",
        metaSecondary = "Saved $savedAgo",
        image = { ArticleImage(saved.imageUrl, null, Modifier.fillMaxSize()) },
        onClick = onOpen,
        modifier = Modifier.padding(
            horizontal = CnSpacing.containerPadding,
            vertical = CnSpacing.sm
        ),
        trailing = {
            CnIconButton(
                icon = PhosphorIcons.bookmarkSimple,
                contentDescription = stringResource(R.string.article_remove_saved),
                onClick = onUnsave,
                size = 36.dp,
                tint = palette.onAccent,
                background = palette.accent,
                borderColor = palette.accent,
                fill = true
            )
        },
        onLongClick = onLongPress,
        onLongClickLabel = actionsLabel,
        selected = selected
    )
}

@Composable
internal fun SavedEmptyState(onBrowse: () -> Unit, modifier: Modifier = Modifier) {
    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        CnEmptyState(
            message = stringResource(R.string.saved_empty_title),
            icon = PhosphorIcons.bookmarkSimple,
            iconSize = 64.dp,
            subMessage = stringResource(R.string.saved_empty_body),
            actionLabel = stringResource(R.string.saved_browse),
            onAction = onBrowse
        )
    }
}

/** A query with no matches: distinct from the empty library, with a way back. */
@Composable
internal fun SavedNoMatchState(onClear: () -> Unit, modifier: Modifier = Modifier) {
    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        CnEmptyState(
            message = stringResource(R.string.saved_no_match_title),
            icon = PhosphorIcons.magnifyingGlass,
            iconSize = 64.dp,
            subMessage = stringResource(R.string.saved_no_match_body),
            actionLabel = stringResource(R.string.saved_clear_search),
            onAction = onClear
        )
    }
}
