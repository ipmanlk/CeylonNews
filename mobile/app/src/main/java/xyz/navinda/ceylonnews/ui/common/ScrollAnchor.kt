package xyz.navinda.ceylonnews.ui.common

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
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
 */
@Composable
internal fun KeyedScrollRestore(
    listState: LazyListState,
    indexOfKey: (String) -> Int,
    contentSettled: () -> Boolean,
    followingKeysOf: (String) -> List<String> = { emptyList() }
) {
    var latch by rememberSaveable(stateSaver = LatchSaver) { mutableStateOf(ScrollLatch(null)) }
    val lookup by rememberUpdatedState(indexOfKey)
    val settled by rememberUpdatedState(contentSettled)
    val following by rememberUpdatedState(followingKeysOf)
    val pending = latch.fromRestore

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
                val nextKeys = following(first.key.toString()) +
                    listState.layoutInfo.visibleItemsInfo.drop(1).map { it.key.toString() }
                ScrollAnchor(
                    first.key.toString(),
                    listState.firstVisibleItemScrollOffset,
                    nextKeys.distinct().take(8)
                )
            }
        }.collect { recorded ->
            if (!latch.fromRestore) latch = ScrollLatch(recorded)
        }
    }

    // Applies the anchor once the reloaded content settles.
    LaunchedEffect(listState, pending) {
        if (!pending) return@LaunchedEffect
        snapshotFlow { settled() }.filter { it }.collect {
            val saved = latch.anchor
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
            latch = ScrollLatch(null)
        }
    }
}
