package xyz.navinda.ceylonnews.ui.history

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.collectAsLazyPagingItems
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.data.model.ArticleEntity
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.components.CnCardCompact
import xyz.navinda.ceylonnews.designsystem.components.CnConfirmDialog
import xyz.navinda.ceylonnews.designsystem.components.CnContentColumn
import xyz.navinda.ceylonnews.designsystem.components.CnEmptyState
import xyz.navinda.ceylonnews.designsystem.components.CnIconButton
import xyz.navinda.ceylonnews.designsystem.components.CnSpinner
import xyz.navinda.ceylonnews.designsystem.components.CnText
import xyz.navinda.ceylonnews.designsystem.components.cnHazeSource
import xyz.navinda.ceylonnews.designsystem.icons.PhosphorIcons
import xyz.navinda.ceylonnews.designsystem.tokens.CnSpacing
import xyz.navinda.ceylonnews.designsystem.tokens.CnType
import xyz.navinda.ceylonnews.designsystem.tokens.LocalCnInsets
import xyz.navinda.ceylonnews.ui.common.ArticleImage
import xyz.navinda.ceylonnews.ui.common.GlassHeader
import xyz.navinda.ceylonnews.ui.common.articleTimeLabel
import xyz.navinda.ceylonnews.ui.common.timeDisplay

/** Everything the history screen can ask the app to do. */
data class HistoryActions(
    val onOpenArticle: (String) -> Unit,
    val onRemoveEntry: (String) -> Unit,
    val onClearHistory: () -> Unit,
    val onBrowseArticles: () -> Unit
)

@Composable
fun HistoryRoute(
    onOpenArticle: (String) -> Unit,
    onBrowseArticles: () -> Unit,
    onBack: () -> Unit = {},
    viewModel: HistoryViewModel = hiltViewModel()
) {
    val items = viewModel.history.collectAsLazyPagingItems()
    HistoryScreen(
        items = items,
        actions = HistoryActions(
            onOpenArticle = onOpenArticle,
            onRemoveEntry = viewModel::removeEntry,
            onClearHistory = viewModel::clearHistory,
            onBrowseArticles = onBrowseArticles
        ),
        onBack = onBack
    )
}

@Composable
fun HistoryScreen(
    items: LazyPagingItems<ArticleEntity>,
    actions: HistoryActions,
    modifier: Modifier = Modifier,
    onBack: () -> Unit = {}
) {
    val now = remember { System.currentTimeMillis() }
    val insets = LocalCnInsets.current
    var headerHeight by rememberSaveable { mutableIntStateOf(0) }
    var confirming by remember { mutableStateOf(false) }

    val refresh = items.loadState.refresh
    Box(modifier = modifier.fillMaxSize()) {
        CnContentColumn {
            when {
                items.itemCount == 0 && refresh is LoadState.Loading -> HistoryLoading(
                    modifier = Modifier.padding(top = headerHeight.dp)
                )

                items.itemCount == 0 && refresh is LoadState.Error -> HistoryError(
                    onRetry = items::retry,
                    modifier = Modifier.padding(top = headerHeight.dp)
                )

                items.itemCount == 0 -> HistoryEmptyState(
                    onBrowse = actions.onBrowseArticles,
                    modifier = Modifier.padding(top = headerHeight.dp)
                )

                else -> LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .cnHazeSource(),
                    contentPadding = PaddingValues(
                        top = headerHeight.dp + CnSpacing.md,
                        bottom = insets.bodyBottom
                    )
                ) {
                    items(
                        count = items.itemCount,
                        key = { index -> items.peek(index)?.id ?: "history-$index" },
                        contentType = { "history" }
                    ) { index ->
                        items[index]?.let { article ->
                            HistoryCard(
                                article = article,
                                now = now,
                                onClick = { actions.onOpenArticle(article.id) },
                                onRemove = { actions.onRemoveEntry(article.id) }
                            )
                        }
                    }
                }
            }
        }
        HistoryHeader(
            showClear = items.itemCount > 0,
            onClear = { confirming = true },
            onBack = onBack,
            onHeight = { headerHeight = it }
        )
    }

    if (confirming) {
        CnConfirmDialog(
            title = stringResource(R.string.history_clear_title),
            message = stringResource(R.string.history_clear_message),
            confirmLabel = stringResource(R.string.history_clear),
            onConfirm = {
                actions.onClearHistory()
                confirming = false
            },
            onDismiss = { confirming = false }
        )
    }
}

@Composable
private fun HistoryHeader(
    showClear: Boolean,
    onClear: () -> Unit,
    onBack: () -> Unit,
    onHeight: (Int) -> Unit
) {
    val palette = LocalCnColors.current
    GlassHeader(onHeight = onHeight) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CnIconButton(
                icon = PhosphorIcons.arrowLeft,
                contentDescription = stringResource(R.string.article_back),
                onClick = onBack,
                tint = palette.textMain,
                autoMirror = true
            )
            Spacer(modifier = Modifier.width(CnSpacing.sm))
            CnText(
                text = stringResource(R.string.history_title),
                style = CnType.h1.copy(fontSize = 28.sp),
                color = palette.textMain,
                heading = true,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (showClear) {
                Spacer(modifier = Modifier.width(CnSpacing.sm))
                CnIconButton(
                    icon = PhosphorIcons.trash,
                    contentDescription = stringResource(R.string.history_clear_action),
                    onClick = onClear,
                    background = palette.card,
                    borderColor = palette.border
                )
            }
        }
    }
}

@Composable
private fun HistoryCard(
    article: ArticleEntity,
    now: Long,
    onClick: () -> Unit,
    onRemove: () -> Unit
) {
    val palette = LocalCnColors.current
    val recency = articleTimeLabel(article.timeDisplay(), now)
    CnCardCompact(
        title = article.title,
        meta = "${article.sourceName} • $recency",
        image = {
            ArticleImage(
                article.imageUrl,
                null,
                Modifier.fillMaxSize(),
                referer = article.imageReferer
            )
        },
        onClick = onClick,
        modifier = Modifier.padding(
            horizontal = CnSpacing.containerPadding,
            vertical = CnSpacing.sm
        ),
        trailing = {
            CnIconButton(
                icon = PhosphorIcons.x,
                contentDescription = stringResource(R.string.history_remove_entry),
                onClick = onRemove,
                size = 36.dp,
                tint = palette.textMuted,
                background = palette.card,
                borderColor = palette.border
            )
        }
    )
}

@Composable
private fun HistoryLoading(modifier: Modifier = Modifier) {
    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        CnSpinner()
    }
}

@Composable
private fun HistoryError(onRetry: () -> Unit, modifier: Modifier = Modifier) {
    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        CnEmptyState(
            message = stringResource(R.string.history_load_failed_title),
            icon = PhosphorIcons.warningCircle,
            iconSize = 64.dp,
            subMessage = stringResource(R.string.history_load_failed_body),
            actionLabel = stringResource(R.string.library_retry),
            onAction = onRetry
        )
    }
}

@Composable
private fun HistoryEmptyState(onBrowse: () -> Unit, modifier: Modifier = Modifier) {
    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        CnEmptyState(
            message = stringResource(R.string.history_empty_title),
            icon = PhosphorIcons.clockCounterClockwise,
            iconSize = 64.dp,
            subMessage = stringResource(R.string.history_empty_body),
            actionLabel = stringResource(R.string.saved_browse),
            onAction = onBrowse
        )
    }
}
