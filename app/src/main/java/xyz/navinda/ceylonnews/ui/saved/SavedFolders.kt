package xyz.navinda.ceylonnews.ui.saved

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.data.model.FolderEntity
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.components.CnConfirmDialog
import xyz.navinda.ceylonnews.designsystem.components.CnDialog
import xyz.navinda.ceylonnews.designsystem.components.CnIconButton
import xyz.navinda.ceylonnews.designsystem.components.CnPill
import xyz.navinda.ceylonnews.designsystem.components.CnSettingRow
import xyz.navinda.ceylonnews.designsystem.components.CnText
import xyz.navinda.ceylonnews.designsystem.components.cnClickable
import xyz.navinda.ceylonnews.designsystem.icons.PhosphorIcons
import xyz.navinda.ceylonnews.designsystem.tokens.CnShadows
import xyz.navinda.ceylonnews.designsystem.tokens.CnShape
import xyz.navinda.ceylonnews.designsystem.tokens.CnSpacing
import xyz.navinda.ceylonnews.designsystem.tokens.CnType
import xyz.navinda.ceylonnews.designsystem.tokens.cnShadow

/**
 * The folder filter row: everything, each folder, and making a new one. A
 * long press on a folder asks before deleting it; its articles stay saved.
 */
@Composable
fun FolderRow(
    folders: List<FolderEntity>,
    activeFolderId: String?,
    onSelect: (String?) -> Unit,
    onNewFolder: () -> Unit,
    onDeleteFolder: (FolderEntity) -> Unit,
    modifier: Modifier = Modifier,
    onRenameFolder: ((FolderEntity, String) -> Unit)? = null
) {
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(
            horizontal = CnSpacing.containerPadding,
            vertical = CnSpacing.sm
        ),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item(key = "folder-all") {
            CnPill(
                text = stringResource(R.string.saved_folders_all),
                selected = activeFolderId == null,
                onClick = { onSelect(null) }
            )
        }
        items(items = folders, key = { it.folderId }) { folder ->
            FolderPill(
                folder = folder,
                selected = activeFolderId == folder.folderId,
                onSelect = { onSelect(folder.folderId) },
                onDelete = { onDeleteFolder(folder) },
                onRename = onRenameFolder?.let { callback ->
                    { name: String -> callback(folder, name) }
                }
            )
        }
        item(key = "folder-new") {
            CnPill(
                text = stringResource(R.string.saved_new_folder),
                selected = false,
                onClick = onNewFolder
            )
        }
    }
}

@Composable
private fun FolderPill(
    folder: FolderEntity,
    selected: Boolean,
    onSelect: () -> Unit,
    onDelete: () -> Unit,
    onRename: ((String) -> Unit)?
) {
    var confirming by remember { mutableStateOf(false) }
    var actionsOpen by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    CnPill(
        text = folder.name,
        selected = selected,
        onClick = onSelect,
        onLongClick = {
            if (onRename == null) confirming = true else actionsOpen = true
        },
        onLongClickLabel = stringResource(
            if (onRename == null) R.string.saved_delete_folder else R.string.menu_actions_label
        ),
        modifier = Modifier
    )
    if (actionsOpen) {
        FolderActionsDialog(
            folder = folder,
            onRename = {
                actionsOpen = false
                renaming = true
            },
            onDelete = {
                actionsOpen = false
                confirming = true
            },
            onDismiss = { actionsOpen = false }
        )
    }
    if (renaming && onRename != null) {
        RenameFolderDialog(
            folder = folder,
            onRename = { name ->
                onRename(name)
                renaming = false
            },
            onDismiss = { renaming = false }
        )
    }
    if (confirming) {
        CnConfirmDialog(
            title = stringResource(R.string.saved_delete_folder),
            message = stringResource(R.string.saved_delete_folder_body),
            confirmLabel = stringResource(R.string.saved_delete),
            onConfirm = {
                confirming = false
                onDelete()
            },
            onDismiss = { confirming = false }
        )
    }
}

/** The folder actions sheet: rename or delete the chosen folder. */
@Composable
private fun FolderActionsDialog(
    folder: FolderEntity,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit
) {
    CnDialog(
        onDismiss = onDismiss,
        title = folder.name
    ) {
        CnSettingRow(
            label = stringResource(R.string.saved_rename_folder),
            onClick = onRename
        )
        CnSettingRow(
            label = stringResource(R.string.saved_delete_folder),
            onClick = onDelete,
            showDivider = false
        )
        Spacer(modifier = Modifier.height(CnSpacing.sm))
    }
}

/** The dialog that renames one folder with the same name limit as a new one. */
@Composable
fun RenameFolderDialog(
    folder: FolderEntity,
    onRename: (String) -> Unit,
    onDismiss: () -> Unit
) {
    FolderNameDialog(
        title = stringResource(R.string.saved_rename_folder),
        fieldLabel = stringResource(R.string.saved_rename_folder),
        initialName = folder.name,
        confirmLabel = stringResource(R.string.saved_rename),
        onConfirm = onRename,
        onDismiss = onDismiss
    )
}

/**
 * The dialog that names a new folder. It focuses the field on open, keeps the
 * name within [FOLDER_NAME_MAX_LENGTH] and never leaves with a blank name.
 */
@Composable
fun NewFolderDialog(onCreate: (String) -> Unit, onDismiss: () -> Unit) {
    FolderNameDialog(
        title = stringResource(R.string.saved_new_folder),
        fieldLabel = stringResource(R.string.saved_new_folder),
        initialName = "",
        confirmLabel = stringResource(R.string.saved_create),
        onConfirm = onCreate,
        onDismiss = onDismiss
    )
}

@Composable
private fun FolderNameDialog(
    title: String,
    fieldLabel: String,
    initialName: String,
    confirmLabel: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var name by remember { mutableStateOf(initialName) }
    val palette = LocalCnColors.current
    val focusRequester = remember { FocusRequester() }
    val confirm = {
        if (name.isNotBlank()) {
            onConfirm(name.trim())
            onDismiss()
        }
    }
    LaunchedEffect(Unit) { focusRequester.requestFocus() }
    CnDialog(
        onDismiss = onDismiss,
        title = title
    ) {
        CnText(
            text = title,
            style = CnType.textSm,
            color = palette.textSecondary
        )
        Spacer(modifier = Modifier.height(CnSpacing.xs))
        BasicTextField(
            value = name,
            onValueChange = { name = it.take(FOLDER_NAME_MAX_LENGTH) },
            textStyle = CnType.settingLabel.copy(color = palette.textMain),
            singleLine = true,
            cursorBrush = SolidColor(palette.accent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { confirm() }),
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(focusRequester)
                .semantics { contentDescription = fieldLabel }
                .clip(CnShape.md)
                .background(palette.cardHover)
                .border(1.dp, palette.border, CnShape.md)
                .padding(horizontal = 14.dp, vertical = 14.dp)
        )
        CnText(
            text = "${name.length}/$FOLDER_NAME_MAX_LENGTH",
            style = CnType.textXs,
            color = palette.textMuted,
            textAlign = TextAlign.End,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = CnSpacing.xs)
        )
        Spacer(modifier = Modifier.height(CnSpacing.md))
        CnSettingRow(
            label = confirmLabel,
            onClick = confirm,
            enabled = name.isNotBlank(),
            showDivider = false
        )
        Spacer(modifier = Modifier.height(CnSpacing.sm))
    }
}

/** The longest folder name the field accepts. */
private const val FOLDER_NAME_MAX_LENGTH = 40

/** The dialog that files the selection into a folder, or back out of folders. */
@Composable
fun MoveDialog(
    folders: List<FolderEntity>,
    onMove: (String?) -> Unit,
    onDismiss: () -> Unit
) {
    CnDialog(
        onDismiss = onDismiss,
        title = stringResource(R.string.saved_move_to)
    ) {
        CnSettingRow(
            label = stringResource(R.string.saved_no_folder),
            onClick = {
                onMove(null)
                onDismiss()
            }
        )
        folders.forEach { folder ->
            CnSettingRow(
                label = folder.name,
                onClick = {
                    onMove(folder.folderId)
                    onDismiss()
                },
                showDivider = false
            )
        }
        Spacer(modifier = Modifier.height(CnSpacing.sm))
    }
}

/** The selection bar: the count with select-all, move and remove. */
@Composable
fun SelectionBar(
    count: Int,
    onClose: () -> Unit,
    onSelectAll: () -> Unit,
    onMove: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalCnColors.current
    Column(
        modifier = modifier
            .cnShadow(CnShadows.md, CnShape.lg)
            .clip(CnShape.lg)
            .background(palette.card)
            .padding(horizontal = CnSpacing.containerPadding, vertical = CnSpacing.sm)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CnIconButton(
                icon = PhosphorIcons.x,
                contentDescription = stringResource(R.string.saved_close_selection),
                onClick = onClose,
                size = 36.dp,
                tint = palette.textMain
            )
            Spacer(modifier = Modifier.width(CnSpacing.sm))
            CnText(
                text = pluralStringResource(R.plurals.saved_selected, count, count),
                style = CnType.settingLabel,
                color = palette.textMain,
                modifier = Modifier.weight(1f)
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            CnText(
                text = stringResource(R.string.saved_select_all),
                style = CnType.textSm,
                color = palette.accent,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .cnClickable(onClick = onSelectAll, role = Role.Button)
                    .padding(vertical = 12.dp)
                    .weight(1f)
            )
            CnText(
                text = stringResource(R.string.saved_move),
                style = CnType.textSm,
                color = palette.accent,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .cnClickable(onClick = onMove, role = Role.Button)
                    .padding(vertical = 12.dp, horizontal = 12.dp)
            )
            CnText(
                text = stringResource(R.string.saved_remove),
                style = CnType.textSm,
                color = palette.accent,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .cnClickable(onClick = onRemove, role = Role.Button)
                    .padding(vertical = 12.dp, horizontal = 12.dp)
            )
        }
    }
}

/** The undo affordance shown while removals wait out their window. */
@Composable
internal fun UndoBar(onUndo: () -> Unit, modifier: Modifier = Modifier) {
    val palette = LocalCnColors.current
    Row(
        modifier = modifier
            .cnShadow(CnShadows.md, CnShape.full)
            .clip(CnShape.full)
            .background(palette.textMain)
            .padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        CnText(
            text = stringResource(R.string.saved_removed),
            style = CnType.pill,
            color = palette.card
        )
        CnText(
            text = stringResource(R.string.saved_undo),
            style = CnType.pill,
            color = palette.card,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .cnClickable(onClick = onUndo, role = Role.Button)
                .padding(horizontal = 12.dp),
            textAlign = TextAlign.Center
        )
    }
}
