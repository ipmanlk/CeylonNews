package xyz.navinda.ceylonnews.ui.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import xyz.navinda.ceylonnews.designsystem.components.CnGlassEdge
import xyz.navinda.ceylonnews.designsystem.components.CnGlassSurface
import xyz.navinda.ceylonnews.designsystem.tokens.CnShadows
import xyz.navinda.ceylonnews.designsystem.tokens.CnSpacing
import xyz.navinda.ceylonnews.designsystem.tokens.LocalCnInsets
import xyz.navinda.ceylonnews.designsystem.tokens.cnShadow

/**
 * The translucent bar at the top of a screen. It clears the status bar, keeps
 * its content in the centred column, and grows a soft shadow once the page has
 * scrolled so the edge reads against the content underneath.
 */
@Composable
fun GlassHeader(
    modifier: Modifier = Modifier,
    scrolled: Boolean = false,
    bottomPadding: Dp = CnSpacing.lg,
    onHeight: (Int) -> Unit = {},
    content: @Composable ColumnScope.() -> Unit
) {
    val insets = LocalCnInsets.current
    val density = LocalDensity.current
    val vertical = if (scrolled) 12.dp else CnSpacing.lg
    CnGlassSurface(
        modifier = modifier
            .fillMaxWidth()
            // The measured height is pixels; the callers use it as a dp offset.
            .onSizeChanged { size ->
                onHeight(with(density) { size.height.toDp().value.roundToInt() })
            }
            .then(
                if (scrolled) {
                    Modifier.cnShadow(CnShadows.sm, RectangleShape)
                } else {
                    Modifier
                }
            ),
        edge = CnGlassEdge.Bottom
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = insets.statusBarTop + vertical, bottom = bottomPadding),
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = CnSpacing.containerMaxWidth)
                    .fillMaxWidth()
                    .padding(horizontal = CnSpacing.containerPadding),
                verticalArrangement = Arrangement.spacedBy(2.dp),
                content = content
            )
        }
    }
}

/**
 * The heading row shared by the Saved, History, Settings and Search screens: an
 * optional leading line and an optional trailing action.
 */
@Composable
fun HeaderTitleRow(
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f), content = content)
        if (trailing != null) {
            trailing()
        }
    }
}
