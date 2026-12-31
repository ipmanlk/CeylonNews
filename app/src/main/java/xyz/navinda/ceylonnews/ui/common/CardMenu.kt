package xyz.navinda.ceylonnews.ui.common

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.data.library.CardMenuController
import xyz.navinda.ceylonnews.data.library.MenuArticle
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.components.CnSettingRow
import xyz.navinda.ceylonnews.designsystem.components.CnSheet
import xyz.navinda.ceylonnews.designsystem.components.CnText
import xyz.navinda.ceylonnews.designsystem.icons.PhosphorIcons
import xyz.navinda.ceylonnews.designsystem.tokens.CnType
import xyz.navinda.ceylonnews.designsystem.tokens.LocalCnContentText
import xyz.navinda.ceylonnews.designsystem.tokens.withContentFont

/**
 * The long-press menu for one article: saving, sharing and the read flag.
 * Sharing hides itself when the article has no link, and the save and read
 * rows name the state they leave behind.
 */
@Composable
fun CardMenu(
    menu: CardMenuController,
    onDismiss: () -> Unit,
    onToggleSave: () -> Unit,
    onShare: (() -> Unit)?,
    onToggleRead: () -> Unit,
    modifier: Modifier = Modifier
) {
    val article = menu.article.collectAsStateWithLifecycle().value ?: return
    val saved = menu.saved.collectAsStateWithLifecycle().value
    CardMenu(
        article = article,
        saved = saved,
        onDismiss = onDismiss,
        onToggleSave = onToggleSave,
        onShare = onShare,
        onToggleRead = onToggleRead,
        modifier = modifier
    )
}

/** The long-press menu drawn from explicit article and saved state. */
@Composable
fun CardMenu(
    article: MenuArticle,
    saved: Boolean,
    onDismiss: () -> Unit,
    onToggleSave: () -> Unit,
    onShare: (() -> Unit)?,
    onToggleRead: () -> Unit,
    modifier: Modifier = Modifier
) {
    CnSheet(onDismiss = onDismiss, modifier = modifier) {
        Column(modifier = Modifier.padding(horizontal = 12.dp)) {
            CnText(
                text = article.title,
                style = CnType.standardTitle.withContentFont(LocalCnContentText.current),
                color = LocalCnColors.current.textMain,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
            )
            CnText(
                text = article.sourceName,
                style = CnType.textSm,
                color = LocalCnColors.current.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 12.dp)
            )
            CnSettingRow(
                label = stringResource(if (saved) R.string.menu_unsave else R.string.menu_save),
                icon = PhosphorIcons.bookmark,
                onClick = onToggleSave,
                showDivider = false
            )
            if (onShare != null) {
                CnSettingRow(
                    label = stringResource(R.string.menu_share),
                    icon = PhosphorIcons.shareNetwork,
                    onClick = onShare,
                    showDivider = false
                )
            }
            CnSettingRow(
                label = stringResource(
                    if (article.isRead) R.string.menu_mark_unread else R.string.menu_mark_read
                ),
                icon = PhosphorIcons.clockCounterClockwise,
                onClick = onToggleRead,
                showDivider = false
            )
        }
    }
}
