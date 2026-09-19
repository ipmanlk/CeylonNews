package xyz.navinda.ceylonnews.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.components.CnSpinner
import xyz.navinda.ceylonnews.designsystem.components.CnText
import xyz.navinda.ceylonnews.designsystem.tokens.CnShadows
import xyz.navinda.ceylonnews.designsystem.tokens.CnShape
import xyz.navinda.ceylonnews.designsystem.tokens.CnSpacing
import xyz.navinda.ceylonnews.designsystem.tokens.CnType
import xyz.navinda.ceylonnews.designsystem.tokens.cnShadow

private val IndicatorHeight = 60.dp
private val RefreshThreshold = CnSpacing.pullToRefreshThreshold

/**
 * The pull-to-refresh wrapper. Dragging down from the top reveals a 60 dp
 * indicator; releasing past the threshold runs [onRefresh]. The caller owns
 * [refreshing] and keeps the indicator up until the refresh finishes, so a fast
 * refresh does not flicker. [topOffset] is the height of the header above the
 * content, which the indicator slides out from underneath so it is never drawn
 * behind the glass.
 */
@Composable
fun CnPullToRefresh(
    refreshing: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    topOffset: Dp = 0.dp,
    content: @Composable BoxScope.() -> Unit
) {
    val pull = remember { mutableFloatStateOf(0f) }
    val connection = remember(onRefresh) {
        object : NestedScrollConnection {
            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource
            ): Offset {
                if (source == NestedScrollSource.UserInput && available.y > 0f) {
                    pull.floatValue =
                        (pull.floatValue + available.y * 0.5f).coerceAtMost(
                            RefreshThreshold.value * 2
                        )
                    return Offset(0f, available.y)
                }
                return Offset.Zero
            }

            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && pull.floatValue > 0f &&
                    available.y < 0f
                ) {
                    val next = (pull.floatValue + available.y).coerceAtLeast(0f)
                    val consumed = next - pull.floatValue
                    pull.floatValue = next
                    return Offset(0f, consumed)
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (pull.floatValue >= RefreshThreshold.value) {
                    onRefresh()
                }
                pull.floatValue = 0f
                return Velocity.Zero
            }
        }
    }
    val progress = if (refreshing) {
        1f
    } else {
        (pull.floatValue / RefreshThreshold.value).coerceIn(
            0f,
            1f
        )
    }
    Box(modifier = modifier.nestedScroll(connection)) {
        content()
        if (progress > 0f) {
            PullIndicator(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .offset {
                        IntOffset(
                            0,
                            (
                                topOffset - IndicatorHeight +
                                    IndicatorHeight * progress
                                ).roundToPx()
                        )
                    }
            )
        }
    }
}

@Composable
private fun PullIndicator(modifier: Modifier = Modifier) {
    val palette = LocalCnColors.current
    Box(
        modifier = modifier
            .testTag("ptr.container")
            .fillMaxWidth()
            .height(IndicatorHeight)
            .padding(horizontal = CnSpacing.containerPadding),
        contentAlignment = Alignment.Center
    ) {
        Row(
            modifier = Modifier
                .cnShadow(CnShadows.md, CnShape.full)
                .clip(CnShape.full)
                .background(palette.card)
                .border(1.dp, palette.border, CnShape.full)
                .padding(horizontal = 20.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.Center
        ) {
            CnSpinner(
                modifier = Modifier.testTag("ptr.spinner"),
                size = 24.dp,
                strokeWidth = 3.dp
            )
            androidx.compose.foundation.layout.Spacer(modifier = Modifier.width(CnSpacing.md))
            CnText(
                text = stringResource(R.string.ptr_refreshing),
                modifier = Modifier.testTag("ptr.text"),
                style = CnType.textSm,
                color = palette.textMain
            )
        }
    }
}
