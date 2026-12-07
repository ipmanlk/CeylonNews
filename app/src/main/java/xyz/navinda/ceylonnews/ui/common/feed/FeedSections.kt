package xyz.navinda.ceylonnews.ui.common.feed

import xyz.navinda.ceylonnews.data.model.FeedItem

/** The three visible feed bands and their offsets into the Paging snapshot. */
internal data class FeedSections(
    val carousel: List<FeedItem>,
    val featured: List<FeedItem>,
    val featuredStart: Int,
    val moreStart: Int,
    val moreCount: Int
)

/** Splits one loaded page without changing the source order or duplicating rows. */
internal fun splitFeedItems(items: List<FeedItem>, includeCarousel: Boolean): FeedSections {
    val carousel = if (includeCarousel) items.take(FEATURED_ITEM_COUNT) else emptyList()
    val featuredStart = carousel.size
    val featured = items.drop(featuredStart).take(FEATURED_ITEM_COUNT)
    val moreStart = featuredStart + featured.size
    return FeedSections(
        carousel = carousel,
        featured = featured,
        featuredStart = featuredStart,
        moreStart = moreStart,
        moreCount = (items.size - moreStart).coerceAtLeast(0)
    )
}
