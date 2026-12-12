package xyz.navinda.ceylonnews.designsystem.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import dev.chrisbanes.haze.HazeState
import xyz.navinda.ceylonnews.designsystem.LocalCnHazeState
import xyz.navinda.ceylonnews.designsystem.tokens.CnSpacing
import xyz.navinda.ceylonnews.designsystem.tokens.LocalCnInsets

/**
 * The glass rail along the start edge. It carries the same destinations as the
 * bottom bar and is shown while the window is wide enough for the side layout,
 * so the extra width widens the content instead of spreading the destinations
 * apart. The destinations scroll when the window is too short to show them all,
 * and the rail clears any side system bar or cutout.
 */
@Composable
fun CnNavRail(
    items: List<CnNavItem>,
    activeIndex: Int?,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    hazeState: HazeState? = LocalCnHazeState.current,
    badgeIndices: Set<Int> = emptySet()
) {
    val insets = LocalCnInsets.current
    CnGlassSurface(
        modifier = modifier
            .fillMaxHeight()
            .width(CnSpacing.railWidth + insets.safeStart),
        hazeState = hazeState,
        edge = CnGlassEdge.End,
        shape = RectangleShape
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(
                    start = insets.safeStart,
                    top = insets.statusBarTop + CnSpacing.lg,
                    bottom = insets.navBottomPadding
                ),
            verticalArrangement = Arrangement.spacedBy(CnSpacing.sm)
        ) {
            items.forEachIndexed { index, item ->
                CnNavItem(
                    item = item,
                    active = index == activeIndex,
                    onClick = { onSelect(index) },
                    indicator = true,
                    showBadge = index in badgeIndices,
                    modifier = Modifier
                        .padding(horizontal = CnSpacing.sm)
                        .fillMaxWidth(),
                    horizontalPadding = CnSpacing.sm
                )
            }
        }
    }
}
