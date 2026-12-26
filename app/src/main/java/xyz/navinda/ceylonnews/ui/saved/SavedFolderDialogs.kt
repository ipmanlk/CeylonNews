package xyz.navinda.ceylonnews.ui.saved

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.data.model.FolderEntity
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.components.CnDialog
import xyz.navinda.ceylonnews.designsystem.components.CnSettingRow
import xyz.navinda.ceylonnews.designsystem.components.CnText
import xyz.navinda.ceylonnews.designsystem.tokens.CnShape
import xyz.navinda.ceylonnews.designsystem.tokens.CnSpacing
import xyz.navinda.ceylonnews.designsystem.tokens.CnType

/** The folder actions sheet: rename or delete the chosen folder. */
@Composable
internal fun FolderActionsDialog(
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
