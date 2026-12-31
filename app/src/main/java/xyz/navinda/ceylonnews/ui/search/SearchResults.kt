package xyz.navinda.ceylonnews.ui.search

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.data.model.ArticleEntity
import xyz.navinda.ceylonnews.data.model.SearchResultItem
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.components.CnText
import xyz.navinda.ceylonnews.designsystem.components.cnClickable
import xyz.navinda.ceylonnews.designsystem.tokens.CnShape
import xyz.navinda.ceylonnews.designsystem.tokens.CnSpacing
import xyz.navinda.ceylonnews.designsystem.tokens.CnType
import xyz.navinda.ceylonnews.designsystem.tokens.LocalCnContentText
import xyz.navinda.ceylonnews.designsystem.tokens.LocalCnInsets
import xyz.navinda.ceylonnews.designsystem.tokens.withContentFont
import xyz.navinda.ceylonnews.ui.common.ArticleImage
import xyz.navinda.ceylonnews.ui.common.KeyedScrollRestore
import xyz.navinda.ceylonnews.ui.common.OnScrollRequest
import xyz.navinda.ceylonnews.ui.common.articleTimeLabel
import xyz.navinda.ceylonnews.ui.common.at
import xyz.navinda.ceylonnews.ui.common.highlightedText
import xyz.navinda.ceylonnews.ui.common.timeDisplay

/** The result list: one standard card per row with a retrying footer. */
@Composable
internal fun SearchResults(
    items: LazyPagingItems<SearchResultItem>,
    actions: SearchActions,
    headerHeight: Int,
    modifier: Modifier = Modifier,
    onOpenMenu: (ArticleEntity) -> Unit,
    scrollTick: Int = 0,
    query: String = "",
    filters: SearchFilterState = SearchFilterState()
) {
    val now = remember { System.currentTimeMillis() }
    val insets = LocalCnInsets.current
    // Held with a plain remember: the keyed scroll restore below owns
    // surviving dispose, and the built-in index saver would clamp against the
    // briefly empty reload and land the list somewhere wrong.
    val listState = remember { LazyListState() }
    KeyedScrollRestore(
        listState = listState,
        indexOfKey = { key -> resultRowFor(items, key) },
        contentSettled = {
            items.loadState.refresh is LoadState.NotLoading && items.itemCount > 0
        }
    )
    val actionsLabel = stringResource(R.string.menu_actions_label)
    val sourceClickLabel = stringResource(R.string.menu_source_label)
    OnScrollRequest(scrollTick) { listState.animateScrollToItem(0) }
    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            top = headerHeight.dp,
            bottom = insets.bodyBottom
        )
    ) {
        item(key = "search-filters") {
            SearchFilterRows(
                filters = filters,
                onToggleSource = actions.onToggleSource,
                onClearSources = actions.onClearSources,
                onSelectLanguage = actions.onSelectLanguage,
                modifier = Modifier.padding(top = CnSpacing.sm)
            )
        }
        items(
            count = items.itemCount,
            key = { index -> items.peek(index)?.article?.id ?: "result-$index" },
            contentType = { "result" }
        ) { index ->
            items.at(index)?.let { result ->
                SearchResultCard(
                    result = result,
                    query = query,
                    now = now,
                    onClick = { actions.onOpenArticle(result.article.id) },
                    actionsLabel = actionsLabel,
                    onLongPress = { onOpenMenu(result.article) },
                    sourceClickLabel = sourceClickLabel,
                    onOpenSource = actions.onOpenSource
                )
            }
        }
        item(key = "search-footer") {
            SearchFooter(items.loadState, items::retry)
        }
    }
}

/**
 * The lazy row of a result key: the filter row sits above the results, so the
 * paging index shifts by [HEADER_ROWS].
 */
private fun resultRowFor(items: LazyPagingItems<SearchResultItem>, key: String): Int {
    for (index in 0 until items.itemCount) {
        if (items.peek(index)?.article?.id == key) return HEADER_ROWS + index
    }
    return -1
}

/** The filter row composed above the results. */
private const val HEADER_ROWS = 1

@Composable
private fun SearchResultCard(
    result: SearchResultItem,
    query: String,
    now: Long,
    onClick: () -> Unit,
    actionsLabel: String = "Show actions",
    onLongPress: (() -> Unit)? = null,
    sourceClickLabel: String = "Show source feed",
    onOpenSource: ((String, String, String?) -> Unit)? = null
) {
    val article = result.article
    val recency = articleTimeLabel(article.timeDisplay(), now)
    val palette = LocalCnColors.current
    val content = LocalCnContentText.current
    val excerpt = result.snippet?.takeIf { it.isNotBlank() }?.let { snippet ->
        highlightedText(
            text = snippet,
            query = query,
            plain = SpanStyle(color = palette.textSecondary),
            mark = SpanStyle(color = palette.accent, fontWeight = FontWeight.Bold)
        )
    } ?: article.excerpt?.let { androidx.compose.ui.text.AnnotatedString(it) }
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .cnClickable(
                    onClick = onClick,
                    role = Role.Button,
                    pressedScale = 0.995f,
                    onLongClick = onLongPress,
                    onLongClickLabel = actionsLabel
                )
                .padding(
                    horizontal = CnSpacing.containerPadding,
                    vertical = 14.dp
                ),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                CnText(
                    text = article.title,
                    style = CnType.latestTitle.withContentFont(content),
                    color = palette.textMain,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
                if (excerpt != null) {
                    Spacer(modifier = Modifier.height(4.dp))
                    CnText(
                        text = excerpt,
                        style = CnType.textSm.withContentFont(content),
                        color = palette.textSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(
                        6.dp
                    ),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CnText(
                        text = article.sourceName,
                        style = CnType.sourceLabel,
                        color = palette.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = if (onOpenSource != null) {
                            Modifier.cnClickable(
                                onClick = {
                                    onOpenSource(
                                        article.sourceId,
                                        article.sourceName,
                                        article.language
                                    )
                                },
                                role = Role.Button,
                                onClickLabel = sourceClickLabel,
                                pressedScale = 1f
                            )
                        } else {
                            Modifier
                        }
                    )
                    CnText(text = "•", style = CnType.textSm, color = palette.textMuted)
                    CnText(
                        text = recency,
                        style = CnType.textSm,
                        color = palette.textMuted,
                        maxLines = 1
                    )
                }
            }
            if (!article.imageUrl.isNullOrBlank()) {
                Spacer(modifier = Modifier.width(12.dp))
                ArticleImage(
                    article.imageUrl,
                    null,
                    Modifier
                        .size(72.dp)
                        .clip(CnShape.sm),
                    referer = article.imageReferer
                )
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = CnSpacing.containerPadding)
                .height(1.dp)
                .background(palette.border)
        )
    }
}

@Composable
private fun SearchFooter(loadState: androidx.paging.CombinedLoadStates, onRetry: () -> Unit) {
    Column(modifier = Modifier.fillMaxWidth()) {
        when {
            loadState.append is LoadState.Loading -> SearchingRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = CnSpacing.lg)
            )

            loadState.append is LoadState.Error -> Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = CnSpacing.containerPadding, vertical = CnSpacing.md),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CnText(
                    text = stringResource(R.string.search_error),
                    style = CnType.textSm,
                    color = LocalCnColors.current.textSecondary,
                    modifier = Modifier.weight(1f)
                )
                CnText(
                    text = stringResource(R.string.search_retry),
                    style = CnType.textSm,
                    color = LocalCnColors.current.accent,
                    modifier = Modifier.cnClickable(onClick = onRetry, role = Role.Button)
                )
            }
        }
    }
}
