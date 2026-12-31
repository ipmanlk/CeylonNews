package xyz.navinda.ceylonnews.ui.common.feed

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.components.CnText
import xyz.navinda.ceylonnews.designsystem.tokens.CnMotion
import xyz.navinda.ceylonnews.designsystem.tokens.CnShadows
import xyz.navinda.ceylonnews.designsystem.tokens.CnShape
import xyz.navinda.ceylonnews.designsystem.tokens.CnSpacing
import xyz.navinda.ceylonnews.designsystem.tokens.CnType
import xyz.navinda.ceylonnews.designsystem.tokens.cnShadow

private val IndicatorHeight = 60.dp
private val RefreshLineHeight = 3.dp
private val RefreshThreshold = CnSpacing.pullToRefreshThreshold
private val RefreshLineMs = 1400

/** The pull distance as a fraction of the threshold, in pixels. */
internal fun refreshFraction(pullPx: Float, thresholdPx: Float): Float =
    if (thresholdPx <= 0f) 1f else (pullPx / thresholdPx).coerceIn(0f, 1f)

/** True when a release may start a refresh, and no refresh is already running. */
internal fun canStartRefresh(pullPx: Float, thresholdPx: Float, refreshing: Boolean): Boolean =
    !refreshing && thresholdPx > 0f && pullPx >= thresholdPx

/**
 * The pull-to-refresh wrapper. Dragging down from the top reveals a short hint;
 * releasing past the threshold runs [onRefresh]. While [refreshing] is true a
 * slim line runs along the header edge instead of a floating pill, so progress
 * never covers the source filters. [topOffset] is the height of the header
 * above the content.
 */
@Composable
fun CnPullToRefresh(
    refreshing: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    refreshProgress: Float = 0f,
    topOffset: Dp = 0.dp,
    content: @Composable BoxScope.() -> Unit
) {
    val pull = remember { mutableFloatStateOf(0f) }
    val triggered = remember { mutableStateOf(false) }
    val refreshingState = rememberUpdatedState(refreshing)
    val refreshAction = rememberUpdatedState(onRefresh)
    val thresholdPx = with(LocalDensity.current) { RefreshThreshold.toPx() }
    LaunchedEffect(refreshing) {
        if (!refreshing) triggered.value = false
    }
    val connection = remember(thresholdPx) {
        object : NestedScrollConnection {
            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource
            ): Offset {
                if (source == NestedScrollSource.UserInput && available.y > 0f &&
                    !refreshingState.value
                ) {
                    pull.floatValue =
                        (pull.floatValue + available.y * 0.5f).coerceAtMost(thresholdPx * 2)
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
                if (!triggered.value &&
                    canStartRefresh(pull.floatValue, thresholdPx, refreshingState.value)
                ) {
                    triggered.value = true
                    refreshAction.value()
                }
                pull.floatValue = 0f
                return Velocity.Zero
            }
        }
    }
    val progress = if (refreshing) {
        1f
    } else {
        refreshFraction(pull.floatValue, thresholdPx)
    }
    val refreshLabel = stringResource(R.string.feed_empty_refresh)
    Box(
        modifier = modifier
            .nestedScroll(connection)
            .semantics {
                customActions = listOf(
                    CustomAccessibilityAction(refreshLabel) {
                        if (refreshing) {
                            false
                        } else {
                            onRefresh()
                            true
                        }
                    }
                )
            }
    ) {
        content()
        if (refreshing) {
            RefreshLine(
                progress = refreshProgress,
                label = stringResource(R.string.ptr_refreshing),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .offset { IntOffset(0, topOffset.roundToPx()) }
            )
        } else if (progress > 0f) {
            PullIndicator(
                released = progress >= 1f,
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

/** A short hint that follows the finger; it disappears when the refresh starts. */
@Composable
private fun PullIndicator(released: Boolean, modifier: Modifier = Modifier) {
    val palette = LocalCnColors.current
    val border = if (released) palette.accent else palette.border
    Box(
        modifier = modifier
            .testTag("ptr.container")
            .fillMaxWidth()
            .height(IndicatorHeight)
            .padding(horizontal = CnSpacing.containerPadding),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .cnShadow(CnShadows.md, CnShape.full)
                .clip(CnShape.full)
                .background(palette.card)
                .border(1.dp, border, CnShape.full)
                .padding(horizontal = 20.dp, vertical = 10.dp)
        ) {
            CnText(
                text = stringResource(
                    if (released) R.string.ptr_release else R.string.ptr_pull
                ),
                modifier = Modifier.testTag("ptr.text"),
                style = CnType.textSm,
                color = if (released) palette.accent else palette.textMain
            )
        }
    }
}

/** The refresh state in the header: completed discovery plus a moving glint. */
@Composable
private fun RefreshLine(progress: Float, label: String, modifier: Modifier = Modifier) {
    val palette = LocalCnColors.current
    val fraction by animateFloatAsState(
        targetValue = progress.coerceIn(0f, 1f),
        animationSpec = tween(CnMotion.themeMs),
        label = "refresh_fraction"
    )
    val transition = rememberInfiniteTransition(label = "refresh_line")
    val shift by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(RefreshLineMs, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "refresh_line_shift"
    )
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(RefreshLineHeight)
            .semantics { contentDescription = label }
    ) {
        drawRect(color = palette.border.copy(alpha = 0.35f))
        val done = size.width * fraction
        if (done > 0f) {
            drawRoundRect(
                color = palette.accent,
                size = Size(done, size.height),
                cornerRadius = CornerRadius(size.height / 2f)
            )
        }
        val segment = size.width * 0.18f
        val start = -segment + (size.width + segment) * shift
        drawRoundRect(
            color = palette.accent.copy(alpha = 0.45f),
            topLeft = Offset(start, 0f),
            size = Size(segment, size.height),
            cornerRadius = CornerRadius(size.height / 2f)
        )
    }
}
