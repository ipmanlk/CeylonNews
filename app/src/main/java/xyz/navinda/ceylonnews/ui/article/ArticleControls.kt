package xyz.navinda.ceylonnews.ui.article

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.LocalCnHazeState
import xyz.navinda.ceylonnews.designsystem.components.CnIcon
import xyz.navinda.ceylonnews.designsystem.components.CnIconButton
import xyz.navinda.ceylonnews.designsystem.components.CnSheet
import xyz.navinda.ceylonnews.designsystem.components.CnText
import xyz.navinda.ceylonnews.designsystem.components.cnClickable
import xyz.navinda.ceylonnews.designsystem.icons.PhosphorIcon
import xyz.navinda.ceylonnews.designsystem.icons.PhosphorIcons
import xyz.navinda.ceylonnews.designsystem.tokens.CnSpacing
import xyz.navinda.ceylonnews.designsystem.tokens.CnType

@Composable
internal fun ArticleFloatingButtons(
    state: ArticleUiState,
    actions: ArticleActions,
    onTextSizeClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalCnColors.current
    val hazeState = LocalCnHazeState.current
    var moreOpen by remember { mutableStateOf(false) }
    Box(modifier = modifier) {
        CnIconButton(
            icon = PhosphorIcons.arrowLeft,
            contentDescription = stringResource(R.string.article_back),
            onClick = actions.onBack,
            modifier = Modifier.align(Alignment.TopStart),
            tint = palette.textMain,
            background = palette.glassBackground,
            borderColor = palette.glassBorder,
            hazeState = hazeState,
            autoMirror = true
        )
        Row(
            modifier = Modifier.align(Alignment.TopEnd),
            horizontalArrangement = Arrangement.spacedBy(CnSpacing.md)
        ) {
            CnIconButton(
                icon = PhosphorIcons.textAa,
                contentDescription = stringResource(R.string.article_text_size),
                onClick = onTextSizeClick,
                tint = palette.textMain,
                background = palette.glassBackground,
                borderColor = palette.glassBorder,
                hazeState = hazeState
            )
            CnIconButton(
                icon = PhosphorIcons.shareNetwork,
                contentDescription = stringResource(R.string.article_share),
                onClick = actions.onShare,
                tint = palette.textMain,
                background = palette.glassBackground,
                borderColor = palette.glassBorder,
                hazeState = hazeState
            )
            CnIconButton(
                icon = PhosphorIcons.bookmarkSimple,
                contentDescription = stringResource(
                    if (state.saved) R.string.article_remove_saved else R.string.article_save
                ),
                onClick = actions.onToggleSaved,
                tint = if (state.saved) palette.onAccent else palette.textMain,
                background = if (state.saved) palette.accentStrong else palette.glassBackground,
                borderColor = if (state.saved) palette.accentStrong else palette.glassBorder,
                fill = state.saved,
                hazeState = hazeState
            )
            CnIconButton(
                icon = PhosphorIcons.dotsThreeVertical,
                contentDescription = stringResource(R.string.menu_actions_label),
                onClick = { moreOpen = true },
                tint = palette.textMain,
                background = palette.glassBackground,
                borderColor = palette.glassBorder,
                hazeState = hazeState
            )
        }
    }
    if (moreOpen) {
        ArticleActionsSheet(
            onCopyLink = {
                moreOpen = false
                actions.onCopyLink()
            },
            onOpenOriginal = {
                moreOpen = false
                state.article?.let { actions.onReadOriginal(it.url) }
            },
            onDismiss = { moreOpen = false }
        )
    }
}

@Composable
private fun ArticleActionsSheet(
    onCopyLink: () -> Unit,
    onOpenOriginal: () -> Unit,
    onDismiss: () -> Unit
) {
    CnSheet(onDismiss = onDismiss) {
        Column(modifier = Modifier.padding(horizontal = 12.dp)) {
            ArticleSheetAction(
                icon = PhosphorIcons.copy,
                label = stringResource(R.string.article_copy_link),
                onClick = onCopyLink
            )
            ArticleSheetAction(
                icon = PhosphorIcons.arrowSquareOut,
                label = stringResource(R.string.article_open_original),
                onClick = onOpenOriginal
            )
        }
    }
}

@Composable
private fun ArticleSheetAction(
    icon: PhosphorIcon,
    label: String,
    onClick: () -> Unit
) {
    val palette = LocalCnColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .cnClickable(onClick = onClick, role = Role.Button, pressedScale = 1f)
            .padding(horizontal = 12.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        CnIcon(
            icon = icon,
            contentDescription = null,
            size = 20.dp,
            tint = palette.accent
        )
        Spacer(modifier = Modifier.width(12.dp))
        CnText(
            text = label,
            style = CnType.settingLabel,
            color = palette.textMain
        )
    }
}
