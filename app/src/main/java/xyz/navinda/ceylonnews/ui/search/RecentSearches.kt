package xyz.navinda.ceylonnews.ui.search

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.components.CnIcon
import xyz.navinda.ceylonnews.designsystem.components.CnPill
import xyz.navinda.ceylonnews.designsystem.components.CnSectionTitle
import xyz.navinda.ceylonnews.designsystem.components.CnText
import xyz.navinda.ceylonnews.designsystem.components.cnClickable
import xyz.navinda.ceylonnews.designsystem.icons.PhosphorIcons
import xyz.navinda.ceylonnews.designsystem.tokens.CnSpacing
import xyz.navinda.ceylonnews.designsystem.tokens.CnType

/**
 * The search landing. It keeps recent searches and the publisher list on
 * screen, so an empty query is a useful starting point rather than a blank
 * page, and a source remains one tap away.
 */
@Composable
internal fun SearchLanding(
    recent: List<String>,
    filters: SearchFilterState,
    actions: SearchActions,
    modifier: Modifier = Modifier
) {
    val palette = LocalCnColors.current
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = CnSpacing.xl)
    ) {
        if (recent.isNotEmpty()) {
            item(key = "recent-title") {
                CnSectionTitle(
                    text = stringResource(R.string.search_recent_title),
                    modifier = Modifier.padding(
                        start = CnSpacing.containerPadding,
                        end = CnSpacing.containerPadding,
                        top = CnSpacing.lg
                    ),
                    action = {
                        CnText(
                            text = stringResource(R.string.search_clear),
                            style = CnType.textSm,
                            color = palette.accent,
                            modifier = Modifier.cnClickable(
                                onClick = actions.onClearRecent,
                                role = Role.Button,
                                onClickLabel = stringResource(R.string.search_clear_recent)
                            )
                        )
                    }
                )
            }
            items(items = recent, key = { it }) { query ->
                RecentSearchRow(
                    query = query,
                    onClick = { actions.onUseRecent(query) },
                    onRemove = { actions.onRemoveRecent(query) }
                )
            }
        }
        item(key = "language-title") {
            CnSectionTitle(
                text = stringResource(R.string.search_language_title),
                modifier = Modifier.padding(
                    start = CnSpacing.containerPadding,
                    end = CnSpacing.containerPadding,
                    top = if (recent.isEmpty()) CnSpacing.lg else CnSpacing.xl
                )
            )
        }
        item(key = "language-row") {
            SearchLanguageRow(
                filters = filters,
                onSelectLanguage = actions.onSelectLanguage
            )
        }
        if (filters.sources.isNotEmpty()) {
            item(key = "sources-title") {
                CnSectionTitle(
                    text = stringResource(R.string.search_browse_sources),
                    modifier = Modifier.padding(
                        start = CnSpacing.containerPadding,
                        end = CnSpacing.containerPadding,
                        top = if (recent.isEmpty()) CnSpacing.lg else CnSpacing.xl
                    )
                )
            }
            item(key = "sources-row") {
                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(
                        horizontal = CnSpacing.containerPadding,
                        vertical = 4.dp
                    ),
                    horizontalArrangement = Arrangement.spacedBy(CnSpacing.sm)
                ) {
                    items(items = filters.sources, key = { it.id }) { source ->
                        CnPill(
                            text = source.name,
                            selected = false,
                            onClick = {
                                actions.onOpenSource(
                                    source.id,
                                    source.name,
                                    filters.languageFilter?.code
                                        ?: filters.effectiveLanguage.code
                                )
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RecentSearchRow(query: String, onClick: () -> Unit, onRemove: () -> Unit) {
    val palette = LocalCnColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .cnClickable(onClick = onClick, role = Role.Button, pressedScale = 1f)
            .padding(horizontal = CnSpacing.containerPadding, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        CnIcon(
            icon = PhosphorIcons.clockCounterClockwise,
            contentDescription = null,
            size = 20.dp,
            tint = palette.textMuted
        )
        Spacer(modifier = Modifier.width(12.dp))
        CnText(
            text = query,
            style = CnType.settingLabel,
            color = palette.textMain,
            modifier = Modifier.weight(1f),
            maxLines = 1
        )
        Box(
            modifier = Modifier
                .size(48.dp)
                .cnClickable(
                    onClick = onRemove,
                    role = Role.Button,
                    onClickLabel = stringResource(R.string.search_remove_recent, query)
                ),
            contentAlignment = Alignment.Center
        ) {
            CnIcon(
                icon = PhosphorIcons.x,
                contentDescription = stringResource(R.string.search_remove_recent, query),
                size = 20.dp,
                tint = palette.textMuted
            )
        }
    }
}
