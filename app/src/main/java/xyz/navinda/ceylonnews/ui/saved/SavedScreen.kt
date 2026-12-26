package xyz.navinda.ceylonnews.ui.saved

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.collectAsLazyPagingItems
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.data.model.FolderEntity
import xyz.navinda.ceylonnews.data.model.SavedEntity
import xyz.navinda.ceylonnews.data.model.SavedSort
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.components.CnContentColumn
import xyz.navinda.ceylonnews.designsystem.components.CnSearchBox
import xyz.navinda.ceylonnews.designsystem.components.CnText
import xyz.navinda.ceylonnews.designsystem.tokens.CnSpacing
import xyz.navinda.ceylonnews.designsystem.tokens.CnType
import xyz.navinda.ceylonnews.designsystem.tokens.LocalCnInsets
import xyz.navinda.ceylonnews.ui.common.CardMenuDialog
import xyz.navinda.ceylonnews.ui.common.GlassHeader
import xyz.navinda.ceylonnews.ui.common.KeyedScrollRestore
import xyz.navinda.ceylonnews.ui.common.LocalFeedback
import xyz.navinda.ceylonnews.ui.common.LibraryCutover
import xyz.navinda.ceylonnews.ui.common.LocalPlatformActions
import xyz.navinda.ceylonnews.ui.common.at

/** Everything the saved screen can ask the app to do. */
data class SavedActions(
    val onOpenArticle: (String) -> Unit,
    val onUnsave: (String) -> Unit,
    val onBrowseArticles: () -> Unit,
    val onOpenMenu: (SavedEntity) -> Unit,
    val onToggleSelect: (String) -> Unit = {},
    val onSelectAll: () -> Unit = {},
    val onClearSelection: () -> Unit = {},
    val onRemoveSelected: () -> Unit = {},
    val onMoveSelected: (String?) -> Unit = {},
    val onSelectFolder: (String?) -> Unit = {},
    val onCreateFolder: (String) -> Unit = {},
    val onDeleteFolder: (FolderEntity) -> Unit = {},
    val onRenameFolder: ((FolderEntity, String) -> Unit)? = null
)

@Composable
fun SavedRoute(
    onOpenArticle: (String) -> Unit,
    onBrowseArticles: () -> Unit,
    scrollTick: Int = 0
) {
    if (LibraryCutover.ENABLED) {
        StoredSavedRoute(
            onOpenArticle = onOpenArticle,
            onBrowseArticles = onBrowseArticles,
            scrollTick = scrollTick
        )
    } else {
        LegacySavedRoute(
            onOpenArticle = onOpenArticle,
            onBrowseArticles = onBrowseArticles,
            scrollTick = scrollTick
        )
    }
}

@Composable
private fun LegacySavedRoute(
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
    val feedback = LocalFeedback.current
    val selectAllError by viewModel.selectAllError.collectAsStateWithLifecycle()
    val selectAllMessage = stringResource(R.string.saved_select_all_failed)
    LaunchedEffect(selectAllError) {
        if (selectAllError) {
            feedback.showToast(selectAllMessage)
            viewModel.acknowledgeSelectAllError()
        }
    }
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
            onSelectAll = viewModel::selectAllMatching,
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
private fun StoredSavedRoute(
    onOpenArticle: (String) -> Unit,
    onBrowseArticles: () -> Unit,
    scrollTick: Int = 0,
    viewModel: StoredSavedViewModel = hiltViewModel()
) {
    val items = viewModel.filtered.collectAsLazyPagingItems()
    val removing by viewModel.removing.collectAsStateWithLifecycle()
    val pending by viewModel.pendingRemoval.collectAsStateWithLifecycle()
    val query by viewModel.searchQuery.collectAsStateWithLifecycle()
    val folders by viewModel.folders.collectAsStateWithLifecycle()
    val activeFolder by viewModel.activeFolder.collectAsStateWithLifecycle()
    val selection by viewModel.selection.collectAsStateWithLifecycle()
    val platformActions = LocalPlatformActions.current
    val feedback = LocalFeedback.current
    val selectAllError by viewModel.selectAllError.collectAsStateWithLifecycle()
    val selectAllMessage = stringResource(R.string.saved_select_all_failed)
    LaunchedEffect(selectAllError) {
        if (selectAllError) {
            feedback.showToast(selectAllMessage)
            viewModel.acknowledgeSelectAllError()
        }
    }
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
            onSelectAll = viewModel::selectAllMatching,
            onClearSelection = viewModel::clearSelection,
            onRemoveSelected = viewModel::removeSelected,
            onMoveSelected = viewModel::moveSelected,
            onSelectFolder = viewModel::selectFolder,
            onCreateFolder = viewModel::createFolder,
            onDeleteFolder = { viewModel.deleteFolder(it.folderId) },
            onRenameFolder = { folder, name -> viewModel.renameFolder(folder.folderId, name) }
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
    var headerHeight by rememberSaveable { mutableIntStateOf(0) }
    var sortOpen by remember { mutableStateOf(false) }
    var newFolderOpen by remember { mutableStateOf(false) }
    var moveOpen by remember { mutableStateOf(false) }
    var selectionBarHeight by remember { mutableIntStateOf(0) }
    var undoBarHeight by remember { mutableIntStateOf(0) }
    val selecting = selection.isNotEmpty()
    val undoVisible = pendingUndoCount > 0
    val selectionHeight = if (selecting) selectionBarHeight.dp else 0.dp
    val undoHeight = if (undoVisible) undoBarHeight.dp else 0.dp
    val overlayHeight = selectionHeight + undoHeight +
        if (selecting && undoVisible) CnSpacing.sm else 0.dp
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
    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(
                start = if (insets.railNavigation) 0.dp else insets.safeStart,
                end = insets.safeEnd
            )
            .imePadding()
    ) {
        CnContentColumn {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    top = headerHeight.dp + CnSpacing.md,
                    bottom = insets.contentBottom(overlayHeight = overlayHeight)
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
                        onDeleteFolder = actions.onDeleteFolder,
                        onRenameFolder = actions.onRenameFolder
                    )
                }
                val refresh = items.loadState.refresh
                if (items.itemCount == 0) {
                    when {
                        refresh is LoadState.Loading -> item(key = "saved-loading") {
                            SavedLoadingState()
                        }

                        refresh is LoadState.Error -> item(key = "saved-error") {
                            SavedErrorState(onRetry = items::retry)
                        }

                        else -> item(key = "saved-empty") {
                            when {
                                query.isNotBlank() -> SavedNoMatchState(onClear = onClearQuery)

                                activeFolderId != null -> SavedFolderEmptyState(
                                    onShowAll = { actions.onSelectFolder(null) }
                                )

                                else -> SavedEmptyState(onBrowse = actions.onBrowseArticles)
                            }
                        }
                    }
                } else {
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
        if (undoVisible) {
            UndoBar(
                onUndo = onUndo,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(
                        bottom = insets.bodyBottom + selectionHeight +
                            if (selecting) CnSpacing.sm else 0.dp
                    )
                    .onSizeChanged { undoBarHeight = it.height }
            )
        }
        if (selecting) {
            SelectionBar(
                count = selection.size,
                onClose = actions.onClearSelection,
                onSelectAll = actions.onSelectAll,
                onMove = { moveOpen = true },
                onRemove = actions.onRemoveSelected,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(
                        start = CnSpacing.containerPadding,
                        end = CnSpacing.containerPadding,
                        bottom = insets.bodyBottom
                    )
                    .onSizeChanged { selectionBarHeight = it.height }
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
