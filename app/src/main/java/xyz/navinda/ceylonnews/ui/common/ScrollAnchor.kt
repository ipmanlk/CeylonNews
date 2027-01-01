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
import kotlin.math.abs
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** The first visible row and its neighbors, held by key across list changes. */
internal data class ScrollAnchor(
    val key: String,
    val offset: Int,
    val index: Int,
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

/** The anchor's row index, whether it is laid out and whether the list has settled. */
private data class RestoreProbe(
    val anchor: ScrollAnchor?,
    val index: Int,
    val laidOut: Boolean,
    val settled: Boolean
)

private val LatchSaver = listSaver<ScrollLatch, Any>(
    save = { latch ->
        latch.anchor?.let {
            listOf(it.key, it.offset, it.index) + it.followingKeys
        } ?: emptyList()
    },
    restore = { saved ->
        ScrollLatch(
            anchor = if (saved.isEmpty()) {
                null
            } else {
                ScrollAnchor(
                    saved[0] as String,
                    saved[1] as Int,
                    saved[2] as Int,
                    saved.drop(3).map { it as String }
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
    missingRowIndex: suspend (String) -> Int? = { null },
    resetTick: Int = 0
) {
    val latch = rememberSaveable(stateSaver = LatchSaver) { mutableStateOf(ScrollLatch(null)) }
    val lookup by rememberUpdatedState(indexOfKey)
    val settled by rememberUpdatedState(contentSettled)
    val following by rememberUpdatedState(followingKeysOf)
    val resolveMissing by rememberUpdatedState(missingRowIndex)
    // The composition watches only the restore flag. Writing a new anchor
    // during a scroll therefore updates saved state without recomposing the
    // screen on every offset change.
    val pending by remember { derivedStateOf { latch.value.fromRestore } }
    // The index the last restore used. While the reader has not scrolled since,
    // a change in the anchor's index means rows were inserted or removed above
    // it, and the position has to be reapplied.
    var restoredIndex by remember { mutableStateOf<Int?>(null) }

    // A release starts a fresh session at the top. Forgetting the old anchor stops
    // the restore from pulling the list back down to the story it left.
    LaunchedEffect(resetTick) {
        if (resetTick == 0) return@LaunchedEffect
        latch.value = ScrollLatch(null)
        restoredIndex = null
    }

    suspend fun scrollToRow(index: Int, offset: Int) {
        // Bring the row into composition first, then place it exactly: a paging
        // reload may not have measured the card yet, and the first scroll
        // otherwise lands one row short.
        listState.scrollToItem(index)
        withTimeoutOrNull(MEASURE_WAIT_MILLIS) {
            snapshotFlow { listState.layoutInfo.visibleItemsInfo }
                .first { items -> items.any { it.index == index && it.size > 0 } }
        }
        // firstVisibleItemScrollOffset is measured from the viewport top, while
        // scrollToItem counts from the content start after the top padding.
        val padding = listState.layoutInfo.beforeContentPadding
        val adjusted = if (index == 0 && offset == 0) 0 else offset + padding
        listState.scrollToItem(index, adjusted)
    }

    /**
     * A paging refresh can drop the anchored row from the loaded window before
     * its page arrives. The placeholder rows keep the absolute index valid, so
     * the reader can be returned to the same slot and let paging reload it.
     */
    suspend fun restoreIndexFallback(saved: ScrollAnchor) {
        val total = listState.layoutInfo.totalItemsCount
        val resolved = resolveMissing(saved.key)
        val target = resolved?.takeIf { it in 0 until total }
            ?: saved.index.takeIf { it in 0 until total }
        if (target != null) {
            scrollToRow(target, saved.offset)
            restoredIndex = target
            latch.value = ScrollLatch(null)
        } else {
            latch.value = ScrollLatch(null)
            restoredIndex = null
        }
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
                    scrolling = listState.isScrollInProgress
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
            if (sample.key.startsWith("placeholder-")) {
                wasScrolling = sample.scrolling
                return@collect
            }
            val saved = latch.value.anchor
            val applied = restoredIndex
            val userScrolling = sample.scrolling || wasScrolling
            if (!userScrolling && saved != null) {
                if (applied != null) {
                    val index = lookup(saved.key)
                    val ready = settled()
                    val visibleIndex = listState.firstVisibleItemIndex
                    if (ready && index >= 0 && (index != applied || visibleIndex != index)) {
                        restoredIndex = index
                        scrollToRow(index, saved.offset)
                    } else if (ready && index < 0) {
                        restoreIndexFallback(saved)
                    }
                }
                wasScrolling = sample.scrolling
                return@collect
            }
            val moved = saved == null ||
                saved.key != sample.key ||
                abs(saved.offset - sample.offset) >= ANCHOR_WRITE_DISTANCE
            if (!moved) {
                wasScrolling = sample.scrolling
                return@collect
            }
            val nextKeys = following(sample.key) +
                listState.layoutInfo.visibleItemsInfo.drop(1).map { it.key.toString() }
            val firstIndex = listState.layoutInfo.visibleItemsInfo.firstOrNull()?.index ?: 0
            latch.value = ScrollLatch(
                ScrollAnchor(sample.key, sample.offset, firstIndex, nextKeys.distinct().take(8))
            )
            restoredIndex = listState.layoutInfo.visibleItemsInfo.firstOrNull()?.index
            wasScrolling = sample.scrolling
        }
    }

    // Applies the anchor as soon as its row exists again, without waiting for
    // the whole paging snapshot to settle. Waiting for every row to load made
    // the list start at the top and jump visibly a moment later.
    LaunchedEffect(listState, pending) {
        if (!pending) return@LaunchedEffect
        snapshotFlow {
            val anchor = latch.value.anchor
            val index = anchor?.let { lookup(it.key) } ?: -1
            RestoreProbe(
                anchor = anchor,
                index = index,
                laidOut = index >= 0 && index < listState.layoutInfo.totalItemsCount,
                settled = settled()
            )
        }.collect { probe ->
            val saved = probe.anchor
            when {
                saved == null -> {
                    latch.value = ScrollLatch(null)
                    restoredIndex = null
                    return@collect
                }

                probe.laidOut -> {
                    scrollToRow(probe.index, saved.offset)
                    restoredIndex = probe.index
                    latch.value = ScrollLatch(saved)
                }

                probe.settled -> {
                    val next = saved.followingKeys.firstNotNullOfOrNull { key ->
                        lookup(key).takeIf { it >= 0 }
                    }
                    if (next == null) {
                        restoreIndexFallback(saved)
                    } else {
                        listState.scrollToItem(next)
                        restoredIndex = next
                        latch.value = ScrollLatch(saved.copy(offset = 0, index = next))
                    }
                }
            }
        }
    }
}

/** How far the first visible offset may drift before it is written again. */
private const val ANCHOR_WRITE_DISTANCE = 32

/** How long to wait for a freshly scrolled row to be measured before applying its offset. */
private const val MEASURE_WAIT_MILLIS = 300L
