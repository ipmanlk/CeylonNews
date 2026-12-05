package xyz.navinda.ceylonnews.ui.common

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.filter

/** The first visible row and its neighbors, held by key across list changes. */
internal data class ScrollAnchor(
    val key: String,
    val offset: Int,
    val followingKeys: List<String> = emptyList()
)

/**
 * The saved position of a list and whether it still waits to be applied. Only
 * a position that came back from saved state triggers a restore; the positions
 * recorded while scrolling are writes, not requests.
 */
private data class ScrollLatch(val anchor: ScrollAnchor?, val fromRestore: Boolean = false)

/** One scroll position sample; [scrolling] marks the end of a gesture or fling. */
private data class ScrollSample(
    val key: String,
    val offset: Int,
    val scrolling: Boolean,
    val totalItems: Int
)

private val LatchSaver = listSaver<ScrollLatch, Any>(
    save = { latch ->
        latch.anchor?.let { listOf(it.key, it.offset) + it.followingKeys } ?: emptyList()
    },
    restore = { saved ->
        ScrollLatch(
            anchor = if (saved.isEmpty()) {
                null
            } else {
                ScrollAnchor(
                    saved[0] as String,
                    saved[1] as Int,
                    saved.drop(2).map { it as String }
                )
            },
            fromRestore = true
        )
    }
)

/**
 * Restores a lazy list's position across an entry's dispose and return.
 *
 * Index-based restore lands wrong after a paging reload: the rows above the
 * anchor arrive asynchronously and the built-in index saver clamps against a
 * briefly empty list, so the deeper the scroll the further the restore drifts.
 * The position is instead recorded as the first visible row's key plus its
 * offset, and reapplied with [LazyListState.scrollToItem] once that row is back
 * in the loaded snapshot. If the row was removed, the first surviving visible
 * neighbor becomes the new anchor instead of sending the reader to the top.
 *
 * The anchor also survives rows inserted above it after the restore: the
 * reader stays on the same story when a resume card, a new page or a refresh
 * changes the rows around it.
 *
 * [indexOfKey] maps a recorded key to its current row index, or -1 when the row
 * is not loaded. [followingKeysOf] supplies nearby rows when the anchor fills
 * the viewport and no following row is visible.
 * [contentSettled] reports that the list reached stable content;
 * a key still missing then is gone, and the restore gives up so tracking can
 * resume. Screens using this should hold the list state with a plain
 * `remember { LazyListState() }` so the index saver does not race the restore.
 * [scrollOffsetAdjustment] is the list's top content padding; restoring a row
 * that was scrolled under the padded header needs it added to the offset.
 *
 * An offset is written only while a gesture is in flight or when it ends, so a
 * content change under a resting list cannot replace the saved anchor.
 */
@Composable
internal fun KeyedScrollRestore(
    listState: LazyListState,
    indexOfKey: (String) -> Int,
    contentSettled: () -> Boolean,
    followingKeysOf: (String) -> List<String> = { emptyList() },
    scrollOffsetAdjustment: Dp = 0.dp
) {
    val latch = rememberSaveable(stateSaver = LatchSaver) { mutableStateOf(ScrollLatch(null)) }
    val lookup by rememberUpdatedState(indexOfKey)
    val settled by rememberUpdatedState(contentSettled)
    val following by rememberUpdatedState(followingKeysOf)
    val adjustment by rememberUpdatedState(scrollOffsetAdjustment)
    val density = LocalDensity.current
    // The composition watches only the restore flag. Writing a new anchor
    // during a scroll therefore updates saved state without recomposing the
    // screen on every offset change.
    val pending by remember { derivedStateOf { latch.value.fromRestore } }
    // The index the last restore used. While the reader has not scrolled since,
    // a change in the anchor's index means rows were inserted or removed above
    // it, and the position has to be reapplied.
    var restoredIndex by remember { mutableStateOf<Int?>(null) }

    suspend fun scrollToRow(index: Int, offset: Int) {
        // Bring the row into composition first, then place it exactly: a paging
        // reload may not have measured the card yet, and the first scroll
        // otherwise lands one row short.
        listState.scrollToItem(index)
        var target = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }
        var tries = 0
        while ((target == null || target.size == 0) && tries < 8) {
            withFrameNanos { }
            target = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }
            tries++
        }
        val adjusted = if (index == 0 && offset == 0) {
            0
        } else {
            offset + with(density) { adjustment.toPx() }.roundToInt()
        }
        listState.scrollToItem(index, adjusted)
    }

    // Records the anchor while the list is interactive. While a restore is
    // pending the early frames describe the reloading list, not the user's
    // position, so they must not overwrite the saved anchor.
    LaunchedEffect(listState, pending) {
        if (pending) return@LaunchedEffect
        var wasScrolling = false
        snapshotFlow {
            val first = listState.layoutInfo.visibleItemsInfo.firstOrNull()
            if (first == null) {
                null
            } else {
                ScrollSample(
                    key = first.key.toString(),
                    offset = listState.firstVisibleItemScrollOffset,
                    scrolling = listState.isScrollInProgress,
                    totalItems = listState.layoutInfo.totalItemsCount
                )
            }
        }.collect { sample ->
            if (sample == null) {
                wasScrolling = false
                return@collect
            }
            if (latch.value.fromRestore) {
                wasScrolling = sample.scrolling
                return@collect
            }
            val saved = latch.value.anchor
            val applied = restoredIndex
            val userScrolling = sample.scrolling || wasScrolling
            if (!userScrolling && saved != null && applied != null) {
                val index = lookup(saved.key)
                val ready = settled()
                if (ready && index >= 0 && index != applied) {
                    restoredIndex = index
                    scrollToRow(index, saved.offset)
                } else if (ready && index < 0) {
                    latch.value = ScrollLatch(null)
                    restoredIndex = null
                }
                wasScrolling = sample.scrolling
                return@collect
            }
            val moved = saved == null ||
                saved.key != sample.key ||
                abs(saved.offset - sample.offset) >= ANCHOR_WRITE_DISTANCE ||
                !sample.scrolling
            if (!moved) {
                wasScrolling = sample.scrolling
                return@collect
            }
            val nextKeys = following(sample.key) +
                listState.layoutInfo.visibleItemsInfo.drop(1).map { it.key.toString() }
            latch.value = ScrollLatch(
                ScrollAnchor(sample.key, sample.offset, nextKeys.distinct().take(8))
            )
            restoredIndex = null
            wasScrolling = sample.scrolling
        }
    }

    // Applies the anchor once the reloaded content settles. The anchor stays in
    // the latch so content changes after the restore can reapply it.
    LaunchedEffect(listState, pending) {
        if (!pending) return@LaunchedEffect
        snapshotFlow { settled() }.filter { it }.collect {
            val saved = latch.value.anchor
            if (saved == null) {
                latch.value = ScrollLatch(null)
                restoredIndex = null
                return@collect
            }
            val index = lookup(saved.key)
            if (index >= 0) {
                scrollToRow(index, saved.offset)
                restoredIndex = index
                latch.value = ScrollLatch(saved)
            } else {
                val next = saved.followingKeys.firstNotNullOfOrNull { key ->
                    lookup(key).takeIf { it >= 0 }
                }
                if (next == null) {
                    latch.value = ScrollLatch(null)
                    restoredIndex = null
                } else {
                    listState.scrollToItem(next)
                    restoredIndex = next
                    latch.value = ScrollLatch(ScrollAnchor(saved.key, 0, saved.followingKeys))
                }
            }
        }
    }
}

/** How far the first visible offset may drift before it is written again. */
private const val ANCHOR_WRITE_DISTANCE = 32
