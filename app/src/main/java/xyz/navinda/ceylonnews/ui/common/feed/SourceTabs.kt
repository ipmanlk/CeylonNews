package xyz.navinda.ceylonnews.ui.common.feed

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.components.CnIcon
import xyz.navinda.ceylonnews.designsystem.components.CnSkeletonBox
import xyz.navinda.ceylonnews.designsystem.components.CnText
import xyz.navinda.ceylonnews.designsystem.components.cnClickable
import xyz.navinda.ceylonnews.designsystem.icons.PhosphorIcons
import xyz.navinda.ceylonnews.designsystem.tokens.CnShape
import xyz.navinda.ceylonnews.designsystem.tokens.CnSpacing
import xyz.navinda.ceylonnews.designsystem.tokens.CnType
import xyz.navinda.ceylonnews.ui.common.SourcePill

/**
 * The home source strip. A pinned All tab and a scrolling list of publisher
 * names read as a section bar rather than a stack of filter buttons, leaving
 * the lead story closer to the top of the page.
 */
@Composable
internal fun SourceTabsRow(
    sources: List<SourcePill>,
    selectedIds: Set<String>,
    onToggle: (String) -> Unit,
    onClear: () -> Unit,
    onMoreSources: () -> Unit,
    modifier: Modifier = Modifier,
    state: LazyListState = rememberLazyListState()
) {
    val palette = LocalCnColors.current
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SourceTab(
                label = stringResource(R.string.home_source_all),
                selected = selectedIds.isEmpty(),
                onClick = onClear,
                modifier = Modifier.padding(start = CnSpacing.containerPadding)
            )
            if (sources.isEmpty()) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    repeat(3) { index ->
                        CnSkeletonBox(
                            modifier = Modifier
                                .width(if (index == 1) 68.dp else 52.dp)
                                .height(12.dp),
                            shape = CnShape.skeletonBar
                        )
                    }
                }
            } else {
                Box(modifier = Modifier.weight(1f)) {
                    LazyRow(
                        modifier = Modifier.fillMaxWidth(),
                        state = state,
                        contentPadding = PaddingValues(
                            start = 12.dp,
                            end = CnSpacing.containerPadding
                        ),
                        horizontalArrangement = Arrangement.spacedBy(20.dp)
                    ) {
                        items(items = sources, key = { it.id }) { source ->
                            SourceTab(
                                label = source.name,
                                selected = source.id in selectedIds,
                                onClick = { onToggle(source.id) }
                            )
                        }
                        item(key = "more-sources") {
                            MoreSourcesTab(onClick = onMoreSources)
                        }
                    }
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .width(24.dp)
                            .fillMaxHeight()
                            .background(
                                Brush.horizontalGradient(
                                    listOf(Color.Transparent, palette.background)
                                )
                            )
                    )
                }
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(palette.border)
        )
    }
}

@Composable
private fun MoreSourcesTab(onClick: () -> Unit) {
    val palette = LocalCnColors.current
    val label = stringResource(R.string.home_more_sources)
    Row(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .cnClickable(
                onClick = onClick,
                role = Role.Button,
                onClickLabel = label,
                pressedScale = 1f
            )
            .padding(horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        CnText(
            text = label,
            style = CnType.sourceTab,
            color = palette.accent,
            maxLines = 1
        )
        CnIcon(
            icon = PhosphorIcons.caretRight,
            contentDescription = null,
            size = 16.dp,
            tint = palette.accent,
            autoMirror = true
        )
    }
}

@Composable
private fun SourceTab(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalCnColors.current
    Column(
        modifier = modifier
            .heightIn(min = 48.dp)
            .width(IntrinsicSize.Max)
            .semantics {
                this.selected = selected
                toggleableState = if (selected) ToggleableState.On else ToggleableState.Off
            }
            .cnClickable(
                onClick = onClick,
                role = Role.Checkbox,
                onClickLabel = label,
                pressedScale = 1f
            )
            .padding(horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier.weight(1f),
            contentAlignment = Alignment.Center
        ) {
            CnText(
                text = label,
                style = if (selected) {
                    CnType.sourceTab.copy(fontWeight = FontWeight.Bold)
                } else {
                    CnType.sourceTab
                },
                color = if (selected) palette.accent else palette.textSecondary,
                maxLines = 1
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(2.dp)
                .background(
                    if (selected) palette.accent else androidx.compose.ui.graphics.Color.Transparent
                )
        )
    }
}
