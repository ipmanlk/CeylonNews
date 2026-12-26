package xyz.navinda.ceylonnews.ui.saved

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.compose.collectAsLazyPagingItems
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.data.model.FolderEntity
import xyz.navinda.ceylonnews.data.model.SavedEntity
import xyz.navinda.ceylonnews.ui.common.CardMenuDialog
import xyz.navinda.ceylonnews.ui.common.LibraryCutover
import xyz.navinda.ceylonnews.ui.common.LocalFeedback
import xyz.navinda.ceylonnews.ui.common.LocalPlatformActions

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
