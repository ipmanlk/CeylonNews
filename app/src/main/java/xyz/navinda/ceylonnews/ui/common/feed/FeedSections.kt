package xyz.navinda.ceylonnews.ui.common.feed

import xyz.navinda.ceylonnews.data.model.FeedItem

/** The three visible feed bands and their offsets into the Paging snapshot. */
internal data class FeedSections(
    val carousel: List<FeedItem>,
    val featured: List<FeedItem?>,
    val featuredStart: Int,
    val moreStart: Int,
    val moreCount: Int
)

/**
 * Splits the snapshot without changing the source order or duplicating rows.
 * A null placeholder keeps its index so a paging refresh can retain the
 * reader's row while the page around it loads.
 */
internal fun splitFeedItems(items: List<FeedItem?>, includeCarousel: Boolean): FeedSections {
    val carouselCount = if (includeCarousel) minOf(items.size, FEATURED_ITEM_COUNT) else 0
    val carousel = items.take(carouselCount).filterNotNull()
    val featured = if (includeCarousel) {
        items.drop(carouselCount).take(FEATURED_ITEM_COUNT)
    } else {
        emptyList()
    }
    val moreStart = carouselCount + featured.size
    return FeedSections(
        carousel = carousel,
        featured = featured,
        featuredStart = carouselCount,
        moreStart = moreStart,
        moreCount = (items.size - moreStart).coerceAtLeast(0)
    )
}
