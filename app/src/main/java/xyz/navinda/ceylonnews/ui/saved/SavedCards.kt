package xyz.navinda.ceylonnews.ui.saved

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.data.model.SavedEntity
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.components.CnCardCompact
import xyz.navinda.ceylonnews.designsystem.components.CnEmptyState
import xyz.navinda.ceylonnews.designsystem.components.CnIconButton
import xyz.navinda.ceylonnews.designsystem.icons.PhosphorIcons
import xyz.navinda.ceylonnews.designsystem.tokens.CnSpacing
import xyz.navinda.ceylonnews.ui.common.ArticleImage
import xyz.navinda.ceylonnews.ui.common.ArticleTimeDisplay
import xyz.navinda.ceylonnews.ui.common.articleTimeLabel
import xyz.navinda.ceylonnews.ui.common.timeDisplay

@Composable
internal fun SavedCard(
    saved: SavedEntity,
    now: Long,
    onOpen: () -> Unit,
    onUnsave: () -> Unit,
    actionsLabel: String = "Show actions",
    onLongPress: (() -> Unit)? = null,
    selected: Boolean = false
) {
    val palette = LocalCnColors.current
    val recency = articleTimeLabel(saved.timeDisplay(), now)
    val savedAgo = articleTimeLabel(ArticleTimeDisplay(saved.savedAt, dateOnly = false), now)
    CnCardCompact(
        title = saved.title,
        meta = "${saved.sourceName} • $recency",
        metaSecondary = stringResource(R.string.saved_time, savedAgo),
        image = {
            ArticleImage(
                saved.imageUrl,
                null,
                Modifier.fillMaxSize(),
                referer = saved.imageReferer
            )
        },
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
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 48.dp),
        contentAlignment = Alignment.Center
    ) {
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
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 48.dp),
        contentAlignment = Alignment.Center
    ) {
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

/** An empty folder keeps the folder controls visible and offers a way back. */
@Composable
internal fun SavedFolderEmptyState(onShowAll: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 48.dp),
        contentAlignment = Alignment.Center
    ) {
        CnEmptyState(
            message = stringResource(R.string.saved_folder_empty_title),
            icon = PhosphorIcons.bookmarkSimple,
            iconSize = 64.dp,
            subMessage = stringResource(R.string.saved_folder_empty_body),
            actionLabel = stringResource(R.string.saved_folder_show_all),
            onAction = onShowAll
        )
    }
}
