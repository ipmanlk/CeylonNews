package xyz.navinda.ceylonnews.ui.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.components.CnEmptyState
import xyz.navinda.ceylonnews.designsystem.components.CnSwitch
import xyz.navinda.ceylonnews.designsystem.components.CnText
import xyz.navinda.ceylonnews.designsystem.components.cnClickable
import xyz.navinda.ceylonnews.designsystem.icons.PhosphorIcons
import xyz.navinda.ceylonnews.designsystem.tokens.CnSpacing
import xyz.navinda.ceylonnews.designsystem.tokens.CnType

/**
 * The persisted Hide-read switch at the top of the feed. The whole row toggles
 * like the switch rows on the settings screen, so the label and the control
 * announce as one target.
 */
@Composable
internal fun HideReadRow(checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    val label = stringResource(R.string.home_hide_read)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .cnClickable(
                onClick = { onCheckedChange(!checked) },
                role = Role.Button,
                onClickLabel = label,
                pressedScale = 1f
            )
            .padding(horizontal = CnSpacing.containerPadding, vertical = CnSpacing.xs),
        verticalAlignment = Alignment.CenterVertically
    ) {
        CnText(
            text = label,
            style = CnType.settingLabel,
            color = LocalCnColors.current.textMain,
            modifier = Modifier.weight(1f)
        )
        CnSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange
        )
    }
}

/** The empty feed while Hide read is on: everything cached is already read. */
@Composable
internal fun AllRead(onShowRead: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = CnSpacing.containerPadding, vertical = CnSpacing.xl),
        contentAlignment = Alignment.Center
    ) {
        CnEmptyState(
            message = stringResource(R.string.home_all_read_title),
            icon = PhosphorIcons.newspaperClipping,
            subMessage = stringResource(R.string.home_all_read_body),
            actionLabel = stringResource(R.string.home_show_read),
            onAction = onShowRead
        )
    }
}
