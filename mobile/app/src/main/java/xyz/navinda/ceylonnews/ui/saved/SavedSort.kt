package xyz.navinda.ceylonnews.ui.saved

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.data.model.SavedSort
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.components.CnDialog
import xyz.navinda.ceylonnews.designsystem.components.CnIcon
import xyz.navinda.ceylonnews.designsystem.components.CnText
import xyz.navinda.ceylonnews.designsystem.components.cnClickable
import xyz.navinda.ceylonnews.designsystem.icons.PhosphorIcons
import xyz.navinda.ceylonnews.designsystem.tokens.CnSpacing
import xyz.navinda.ceylonnews.designsystem.tokens.CnType

/** The human name of a saved-list order. */
@Composable
fun sortName(sort: SavedSort): String = stringResource(
    when (sort) {
        SavedSort.NewestSaved -> R.string.saved_sort_newest
        SavedSort.OldestSaved -> R.string.saved_sort_oldest
        SavedSort.NewestPublished -> R.string.saved_sort_published
    }
)

/** The sort row: the active order with a caret that opens the choices. */
@Composable
fun SortRow(sort: SavedSort, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val palette = LocalCnColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .cnClickable(
                onClick = onClick,
                role = Role.Button,
                onClickLabel = stringResource(R.string.saved_sort),
                pressedScale = 1f
            )
            .padding(horizontal = CnSpacing.containerPadding, vertical = CnSpacing.sm),
        verticalAlignment = Alignment.CenterVertically
    ) {
        CnText(
            text = stringResource(R.string.saved_sort),
            style = CnType.textSm,
            color = palette.textMuted
        )
        Spacer(modifier = Modifier.width(CnSpacing.sm))
        CnText(
            text = sortName(sort),
            style = CnType.settingLabel,
            color = palette.textMain,
            modifier = Modifier.weight(1f)
        )
        CnIcon(
            icon = PhosphorIcons.caretRight,
            contentDescription = null,
            size = 20.dp,
            tint = palette.textMuted,
            autoMirror = true
        )
    }
}

/** The sort choices in the app's dialog. */
@Composable
fun SortDialog(
    current: SavedSort,
    onSelect: (SavedSort) -> Unit,
    onDismiss: () -> Unit
) {
    CnDialog(
        onDismiss = onDismiss,
        title = stringResource(R.string.saved_sort)
    ) {
        SavedSort.entries.forEach { sort ->
            SortChoiceRow(
                sort = sort,
                selected = sort == current,
                onClick = { onSelect(sort) }
            )
        }
        Spacer(modifier = Modifier.height(CnSpacing.sm))
    }
}

@Composable
private fun SortChoiceRow(sort: SavedSort, selected: Boolean, onClick: () -> Unit) {
    val palette = LocalCnColors.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .cnClickable(onClick = onClick, role = Role.Button, pressedScale = 1f)
            .padding(vertical = 14.dp)
    ) {
        CnText(
            text = sortName(sort),
            style = CnType.settingLabel,
            color = if (selected) palette.accent else palette.textMain
        )
    }
}
