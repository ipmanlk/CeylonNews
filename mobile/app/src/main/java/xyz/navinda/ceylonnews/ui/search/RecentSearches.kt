package xyz.navinda.ceylonnews.ui.search

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.components.CnIcon
import xyz.navinda.ceylonnews.designsystem.components.CnSectionTitle
import xyz.navinda.ceylonnews.designsystem.components.CnText
import xyz.navinda.ceylonnews.designsystem.components.cnClickable
import xyz.navinda.ceylonnews.designsystem.icons.PhosphorIcons
import xyz.navinda.ceylonnews.designsystem.tokens.CnSpacing
import xyz.navinda.ceylonnews.designsystem.tokens.CnType

/** The recent searches shown before a query is long enough to run. */
@Composable
internal fun RecentSearches(
    recent: List<String>,
    actions: SearchActions,
    modifier: Modifier = Modifier
) {
    val palette = LocalCnColors.current
    Column(modifier = modifier.fillMaxSize()) {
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
        recent.forEach { query ->
            RecentSearchRow(
                query = query,
                onClick = { actions.onUseRecent(query) },
                onRemove = { actions.onRemoveRecent(query) }
            )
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
