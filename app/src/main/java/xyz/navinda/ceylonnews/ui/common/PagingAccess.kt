package xyz.navinda.ceylonnews.ui.common

import androidx.paging.compose.LazyPagingItems

/**
 * The item at [index] when the current snapshot still holds it. After a filter
 * change the snapshot swaps while a scrolled-in row still composes, and the
 * accessor throws on an index past the new count. Reading the count first keeps
 * the read inside the loaded range, and the visit still tells Paging which
 * items the viewport reached.
 */
internal fun <T : Any> LazyPagingItems<T>.at(index: Int): T? =
    if (index < itemCount) get(index) else null
