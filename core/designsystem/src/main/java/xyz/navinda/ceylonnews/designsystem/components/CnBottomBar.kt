package xyz.navinda.ceylonnews.designsystem.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import dev.chrisbanes.haze.HazeState
import xyz.navinda.ceylonnews.designsystem.LocalCnHazeState
import xyz.navinda.ceylonnews.designsystem.tokens.CnInsets
import xyz.navinda.ceylonnews.designsystem.tokens.CnSpacing
import xyz.navinda.ceylonnews.designsystem.tokens.LocalCnInsets

/**
 * The glass bar along the bottom of the app, used while the window is too
 * narrow for the side rail. The caller passes which destination is active; a
 * pushed screen passes none, so every destination reads as inactive. The bar
 * keeps a clear strip above the gesture bar.
 */
@Composable
fun CnBottomBar(
    items: List<CnNavItem>,
    activeIndex: Int?,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    hazeState: HazeState? = LocalCnHazeState.current,
    badgeIndices: Set<Int> = emptySet()
) {
    val insets: CnInsets = LocalCnInsets.current
    CnGlassSurface(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = CnSpacing.navHeight),
        hazeState = hazeState,
        edge = CnGlassEdge.Top,
        shape = RectangleShape,
        opaque = true
    ) {
        Row(
            modifier = Modifier
                .defaultMinSize(minHeight = CnSpacing.navHeight)
                .padding(
                    start = insets.safeStart,
                    end = insets.safeEnd,
                    bottom = insets.navBottomPadding
                ),
            horizontalArrangement = Arrangement.SpaceAround,
            verticalAlignment = Alignment.CenterVertically
        ) {
            items.forEachIndexed { index, item ->
                CnNavItem(
                    item = item,
                    active = index == activeIndex,
                    onClick = { onSelect(index) },
                    showBadge = index in badgeIndices,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}
