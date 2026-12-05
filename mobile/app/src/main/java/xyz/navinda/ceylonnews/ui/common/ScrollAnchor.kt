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
import androidx.compose.runtime.snapshotFlow
import kotlin.math.abs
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
private data class ScrollSample(val key: String, val offset: Int, val scrolling: Boolean)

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
 * [indexOfKey] maps a recorded key to its current row index, or -1 when the row
 * is not loaded. [followingKeysOf] supplies nearby rows when the anchor fills
 * the viewport and no following row is visible.
 * [contentSettled] reports that the list reached stable content;
 * a key still missing then is gone, and the restore gives up so tracking can
 * resume. Screens using this should hold the list state with a plain
 * `remember { LazyListState() }` so the index saver does not race the restore.
 *
 * An offset is written only after it moves far enough to matter or the list
 * comes to rest, so a scroll frame does not rewrite the saved anchor.
 */
@Composable
internal fun KeyedScrollRestore(
    listState: LazyListState,
    indexOfKey: (String) -> Int,
    contentSettled: () -> Boolean,
    followingKeysOf: (String) -> List<String> = { emptyList() }
) {
    val latch = rememberSaveable(stateSaver = LatchSaver) { mutableStateOf(ScrollLatch(null)) }
    val lookup by rememberUpdatedState(indexOfKey)
    val settled by rememberUpdatedState(contentSettled)
    val following by rememberUpdatedState(followingKeysOf)
    // The composition watches only the restore flag. Writing a new anchor
    // during a scroll therefore updates saved state without recomposing the
    // screen on every offset change.
    val pending by remember { derivedStateOf { latch.value.fromRestore } }

    // Records the anchor while the list is interactive. While a restore is
    // pending the early frames describe the reloading list, not the user's
    // position, so they must not overwrite the saved anchor.
    LaunchedEffect(listState, pending) {
        if (pending) return@LaunchedEffect
        snapshotFlow {
            val first = listState.layoutInfo.visibleItemsInfo.firstOrNull()
            if (first == null) {
                null
            } else {
                ScrollSample(
                    key = first.key.toString(),
                    offset = listState.firstVisibleItemScrollOffset,
                    scrolling = listState.isScrollInProgress
                )
            }
        }.collect { sample ->
            if (sample == null || latch.value.fromRestore) return@collect
            val previous = latch.value.anchor
            val moved = previous == null ||
                previous.key != sample.key ||
                abs(previous.offset - sample.offset) >= ANCHOR_WRITE_DISTANCE ||
                !sample.scrolling
            if (!moved) return@collect
            val nextKeys = following(sample.key) +
                listState.layoutInfo.visibleItemsInfo.drop(1).map { it.key.toString() }
            latch.value = ScrollLatch(
                ScrollAnchor(sample.key, sample.offset, nextKeys.distinct().take(8))
            )
        }
    }

    // Applies the anchor once the reloaded content settles.
    LaunchedEffect(listState, pending) {
        if (!pending) return@LaunchedEffect
        snapshotFlow { settled() }.filter { it }.collect {
            val saved = latch.value.anchor
            if (saved != null) {
                val index = lookup(saved.key)
                if (index >= 0) {
                    listState.scrollToItem(index, saved.offset)
                } else {
                    val next = saved.followingKeys.firstNotNullOfOrNull { key ->
                        lookup(key).takeIf { it >= 0 }
                    }
                    if (next != null) listState.scrollToItem(next)
                }
            }
            latch.value = ScrollLatch(null)
        }
    }
}

/** How far the first visible offset may drift before it is written again. */
private const val ANCHOR_WRITE_DISTANCE = 32
