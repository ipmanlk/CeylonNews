package xyz.navinda.ceylonnews.ui.common.feed

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.paging.compose.LazyPagingItems
import java.time.Instant
import kotlinx.coroutines.flow.distinctUntilChanged
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.data.feed.FeedScroll
import xyz.navinda.ceylonnews.data.model.FeedItem
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.components.CnEmptyState
import xyz.navinda.ceylonnews.designsystem.components.CnText
import xyz.navinda.ceylonnews.designsystem.icons.PhosphorIcons
import xyz.navinda.ceylonnews.designsystem.tokens.CnSpacing
import xyz.navinda.ceylonnews.designsystem.tokens.CnType
import xyz.navinda.ceylonnews.ingest.timeline.NetworkState

/** The live feed session a list screen draws around its stories, with its actions. */
data class FeedSessionUi(
    val state: FeedUiState,
    val onScroll: (FeedScroll) -> Unit,
    val onRetry: () -> Unit,
    val onRefresh: () -> Unit,
    val onKeepLooking: () -> Unit,
    val onReleaseHeld: () -> Unit
)

/** Reports what the reader can see, once per change of the visible rows. */
@Composable
internal fun FeedScrollReporter(
    session: FeedSessionUi,
    listState: LazyListState,
    rows: List<FeedRow>,
    items: LazyPagingItems<FeedItem>
) {
    val currentRows by rememberUpdatedState(rows)
    val report by rememberUpdatedState(session.onScroll)
    LaunchedEffect(listState, items) {
        snapshotFlow {
            val visible = listState.layoutInfo.visibleItemsInfo
            VisibleRows(
                first = visible.firstOrNull()?.index ?: -1,
                last = visible.lastOrNull()?.index ?: -1,
                atTop = listState.firstVisibleItemIndex == 0,
                rows = currentRows,
                count = items.itemCount
            )
        }
            .distinctUntilChanged()
            .collect { visible -> feedScrollOf(visible, items)?.let(report) }
    }
}

internal data class VisibleRows(
    val first: Int,
    val last: Int,
    val atTop: Boolean,
    val rows: List<FeedRow>,
    val count: Int
)

/** Translates visible rows to stories; null while no story is on screen. */
private fun feedScrollOf(visible: VisibleRows, items: LazyPagingItems<FeedItem>): FeedScroll? {
    val indices = visibleStoryIndices(visible)
    val first = indices.firstOrNull() ?: return null
    val last = indices.last()
    val stories = indices.mapNotNull { index ->
        if (index < items.itemCount) items.peek(index)?.article else null
    }
    val firstStory = stories.firstOrNull() ?: return null
    val lastStory = stories.last()
    return FeedScroll(
        firstVisibleId = firstStory.id,
        lastVisibleId = lastStory.id,
        firstVisibleIndex = first,
        lastVisibleIndex = last,
        totalCount = visible.count,
        atTop = visible.atTop,
        visibleArticleIds = stories.map { it.id },
        firstVisibleSortAt = Instant.ofEpochMilli(firstStory.sortAt),
        lastVisibleSortAt = Instant.ofEpochMilli(lastStory.sortAt)
    )
}

/** The feed positions of the stories inside the visible rows, in order. */
internal fun visibleStoryIndices(visible: VisibleRows): List<Int> {
    if (visible.first < 0 || visible.last < visible.first) return emptyList()
    return (visible.first..visible.last).flatMap { index ->
        when (val row = visible.rows.getOrNull(index)) {
            is FeedRow.Story -> listOf(row.snapshotIndex)
            is FeedRow.Placeholder -> listOf(row.snapshotIndex)
            is FeedRow.Carousel -> row.stories.indices.toList()
            else -> emptyList()
        }
    }
}

/**
 * Shows held stories and takes the reader to them. A fresh session starts at the top, and
 * the list scrolls there once the release is applied, even when the first story is the
 * same one as before.
 */
@Composable
internal fun rememberReleaseHeld(
    session: FeedSessionUi,
    listState: LazyListState
): () -> Unit {
    val releaseTick = session.state.releaseTick
    var waitingTick by remember { mutableStateOf(0) }
    LaunchedEffect(releaseTick) {
        if (waitingTick == 0 || releaseTick < waitingTick) return@LaunchedEffect
        waitingTick = 0
        listState.scrollToItem(0)
    }
    return {
        waitingTick = session.state.releaseTick + 1
        session.onReleaseHeld()
    }
}

/** Marks where stories may be missing while older ones are shown without a connection. */
@Composable
internal fun FeedGapDivider(modifier: Modifier = Modifier) {
    CnText(
        text = stringResource(R.string.feed_session_divider),
        style = CnType.textSm,
        color = LocalCnColors.current.textSecondary,
        textAlign = TextAlign.Center,
        modifier = modifier
            .testTag("feed.gapDivider")
            .fillMaxWidth()
            .padding(horizontal = CnSpacing.containerPadding, vertical = CnSpacing.md)
    )
}

/** Whether an empty session has a reason the reader should see instead of "no stories". */
internal fun FeedUiState.hasLoadProblem(): Boolean = network != NetworkState.READY || loadFailed

/** Explains an empty first load: no connection allowed, or every source failed. */
@Composable
internal fun FeedLoadProblem(state: FeedUiState, onRetry: () -> Unit) {
    val message = when (state.network) {
        NetworkState.OFFLINE -> R.string.feed_empty_offline
        NetworkState.MOBILE_DATA_OFF -> R.string.feed_empty_mobile_off
        NetworkState.DATA_SAVER -> R.string.feed_empty_data_saver
        NetworkState.READY -> R.string.home_error_body
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = CnSpacing.containerPadding, vertical = CnSpacing.xl),
        contentAlignment = Alignment.Center
    ) {
        CnEmptyState(
            message = stringResource(R.string.home_error_title),
            icon = PhosphorIcons.warningCircle,
            subMessage = stringResource(message),
            actionLabel = stringResource(R.string.home_try_again),
            onAction = onRetry
        )
    }
}
