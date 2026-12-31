package xyz.navinda.ceylonnews.ui.common.feed

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.designsystem.components.CnPill
import xyz.navinda.ceylonnews.designsystem.tokens.CnSpacing
import xyz.navinda.ceylonnews.ui.common.SourcePill

/** The horizontal source filter. "All" is active while nothing is selected. */
@Composable
fun SourcePillsRow(
    sources: List<SourcePill>,
    selectedIds: Set<String>,
    onToggle: (String) -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
    state: LazyListState = rememberLazyListState()
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        CnPill(
            text = stringResource(R.string.home_source_all),
            selected = selectedIds.isEmpty(),
            onClick = onClear,
            modifier = Modifier.padding(
                start = CnSpacing.containerPadding,
                end = 8.dp
            )
        )
        LazyRow(
            modifier = Modifier.weight(1f),
            state = state,
            contentPadding = PaddingValues(end = CnSpacing.containerPadding),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(items = sources, key = { it.id }) { source ->
                CnPill(
                    text = source.name,
                    selected = source.id in selectedIds,
                    onClick = { onToggle(source.id) }
                )
            }
        }
    }
}
