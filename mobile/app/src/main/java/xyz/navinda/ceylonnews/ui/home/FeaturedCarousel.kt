package xyz.navinda.ceylonnews.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.data.db.FeedItem
import xyz.navinda.ceylonnews.data.model.CardRecipe
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.components.cnClickable
import xyz.navinda.ceylonnews.designsystem.tokens.CnShape
import xyz.navinda.ceylonnews.designsystem.tokens.CnSpacing

internal const val FEATURED_ITEM_COUNT = 4

/**
 * A swipeable group of the feed's lead stories. One full-width hero keeps the
 * feed hierarchy intact while the pager and its indicators make the remaining
 * lead stories discoverable without pushing them below the fold.
 */
@Composable
internal fun FeaturedCarousel(
    items: List<FeedItem>,
    now: Long,
    onOpenArticle: (String) -> Unit,
    onOpenMenu: (FeedItem) -> Unit,
    onOpenSource: (String, String) -> Unit,
    readLabel: String,
    actionsLabel: String,
    sourceClickLabel: String,
    modifier: Modifier = Modifier
) {
    if (items.isEmpty()) return

    val pagerState = rememberPagerState { items.size }
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val currentPage = pagerState.currentPage.coerceIn(0, items.lastIndex)
    val pageLabel = stringResource(
        R.string.home_featured_page,
        currentPage + 1,
        items.size
    )

    LaunchedEffect(lifecycle, pagerState, items) {
        if (items.size < 2) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            snapshotFlow { pagerState.currentPage to pagerState.isScrollInProgress }
                .collectLatest { (page, isScrolling) ->
                    if (isScrolling || items.isEmpty()) return@collectLatest
                    delay(FEATURED_AUTO_ADVANCE_MILLIS)
                    if (!pagerState.isScrollInProgress) {
                        scope.launch {
                            pagerState.animateScrollToPage((page + 1) % items.size)
                        }
                    }
                }
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("featuredCarousel")
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(featuredPagerHeight(maxWidth))
                    .semantics { contentDescription = pageLabel }
                    .testTag("featuredPager"),
                beyondViewportPageCount = 1,
                // The list swaps while the pager still holds a page past the
                // new count, so both reads tolerate the missing index for the
                // frame until the state catches up.
                key = { index -> items.getOrNull(index)?.article?.id ?: "featured-page-$index" }
            ) { page ->
                val item = items.getOrNull(page) ?: return@HorizontalPager
                FeedCard(
                    index = 0,
                    item = item,
                    now = now,
                    onClick = { onOpenArticle(item.article.id) },
                    modifier = Modifier.fillMaxSize(),
                    readLabel = readLabel,
                    actionsLabel = actionsLabel,
                    onLongPress = { onOpenMenu(item) },
                    sourceClickLabel = sourceClickLabel,
                    onOpenSource = onOpenSource,
                    recipeOverride = CardRecipe.Hero,
                    cardModifier = Modifier.fillMaxSize(),
                    cardBottomPadding = CnSpacing.none
                )
            }
        }
        if (items.size > 1) {
            FeaturedPageIndicator(
                pageCount = items.size,
                currentPage = currentPage,
                pageLabel = pageLabel,
                onPageSelected = { page ->
                    scope.launch { pagerState.animateScrollToPage(page) }
                }
            )
        }
    }
}

/** The pager grows with the user's content scale without becoming a tall feed wall. */
@Composable
private fun featuredPagerHeight(width: Dp) =
    (
        maxOf(CnSpacing.featuredPagerMinHeight, width * FEATURED_HEIGHT_RATIO) +
            CnSpacing.featuredPagerScaleGrowth * (LocalDensity.current.fontScale - 1f)
                .coerceAtLeast(0f)
        ).coerceIn(CnSpacing.featuredPagerMinHeight, CnSpacing.featuredPagerMaxHeight)

private const val FEATURED_HEIGHT_RATIO = 0.6f
internal const val FEATURED_AUTO_ADVANCE_MILLIS = 6_000L

@Composable
private fun FeaturedPageIndicator(
    pageCount: Int,
    currentPage: Int,
    pageLabel: String,
    onPageSelected: (Int) -> Unit
) {
    val palette = LocalCnColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .semantics { contentDescription = pageLabel }
            .testTag("featuredIndicator"),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        repeat(pageCount) { page ->
            val selected = page == currentPage
            val label = stringResource(
                R.string.home_featured_select,
                page + 1
            )
            val indicatorLabel = if (selected) pageLabel else label
            Box(
                modifier = Modifier
                    .size(CnSpacing.touchTarget)
                    .cnClickable(
                        onClick = { onPageSelected(page) },
                        role = Role.Tab,
                        onClickLabel = label,
                        pressedScale = 0.96f
                    )
                    .semantics {
                        this.selected = selected
                        contentDescription = indicatorLabel
                    }
                    .testTag("featuredPageIndicator-$page"),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .width(
                            if (selected) {
                                CnSpacing.featuredIndicatorSelectedWidth
                            } else {
                                CnSpacing.featuredIndicatorDotSize
                            }
                        )
                        .height(CnSpacing.featuredIndicatorDotSize)
                        .clip(CnShape.full)
                        .background(if (selected) palette.accent else palette.border)
                )
            }
        }
    }
}
