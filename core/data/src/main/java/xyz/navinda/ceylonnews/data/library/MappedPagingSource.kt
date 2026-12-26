package xyz.navinda.ceylonnews.data.library

import androidx.paging.PagingSource
import androidx.paging.PagingState

/**
 * Applies a pure transform to each page of another offset-keyed paging source.
 * Invalidation travels both ways, and the refresh key clips the anchor position
 * the same way the room limit-offset source does so a refresh keeps the reader's
 * place instead of jumping to the top.
 */
internal class MappedPagingSource<V : Any, T : Any>(
    private val source: PagingSource<Int, V>,
    private val transform: (V) -> T
) : PagingSource<Int, T>() {
    init {
        registerInvalidatedCallback { source.invalidate() }
        source.registerInvalidatedCallback { invalidate() }
    }

    override val jumpingSupported: Boolean get() = source.jumpingSupported

    override val keyReuseSupported: Boolean get() = source.keyReuseSupported

    override suspend fun load(params: LoadParams<Int>): LoadResult<Int, T> =
        when (val result = source.load(params)) {
            is LoadResult.Page -> LoadResult.Page(
                data = result.data.map(transform),
                prevKey = result.prevKey,
                nextKey = result.nextKey,
                itemsBefore = result.itemsBefore,
                itemsAfter = result.itemsAfter
            )

            is LoadResult.Error -> LoadResult.Error(result.throwable)

            is LoadResult.Invalid -> LoadResult.Invalid()
        }

    override fun getRefreshKey(state: PagingState<Int, T>): Int? =
        state.anchorPosition?.let { anchor ->
            (anchor - state.config.initialLoadSize / 2).coerceAtLeast(0)
        }
}
