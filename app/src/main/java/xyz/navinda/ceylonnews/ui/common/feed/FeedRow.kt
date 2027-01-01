package xyz.navinda.ceylonnews.ui.common.feed

import xyz.navinda.ceylonnews.data.model.FeedItem
import xyz.navinda.ceylonnews.data.model.ResumeEntry

internal const val FEATURED_ITEM_COUNT = 4

/**
 * One composed row of a feed list. Rows are addressed by key so a scroll
 * position can be restored by row identity after the list reloads, and the
 * row list is the single source the LazyColumn and the restore lookup share.
 */
internal sealed interface FeedRow {
    val key: String

    /** The source filter pills. */
    data object Pills : FeedRow {
        override val key: String = "pills"
    }

    /** The continue-reading row. */
    data class Resume(val entry: ResumeEntry) : FeedRow {
        override val key: String = "resume"
    }

    /** The state shown when every loaded story is read. */
    data object AllRead : FeedRow {
        override val key: String = "all-read"
    }

    /** The state shown when the feed has no cached stories. */
    data object Empty : FeedRow {
        override val key: String = "empty-feed"
    }

    /** A source outage note, which is not a story slot. */
    data object Outage : FeedRow {
        override val key: String = "source-outage"
    }

    /** The featured carousel band. */
    data class Carousel(val stories: List<FeedItem>) : FeedRow {
        override val key: String = "featured-carousel"
    }

    /** A story in the latest feed river. */
    data class Story(val articleId: String, val snapshotIndex: Int) : FeedRow {
        override val key: String = articleId
    }

    /** A story slot the feed has counted but not loaded yet. */
    data class Placeholder(val snapshotIndex: Int) : FeedRow {
        override val key: String = "placeholder-$snapshotIndex"
    }

    /** The section title above the compact band. */
    data class MoreStories(val visible: Boolean) : FeedRow {
        override val key: String = "more-stories"
    }

    /** The loading and retry footer. */
    data object Footer : FeedRow {
        override val key: String = "footer"
    }
}

/**
 * The home front page: the source strip, the opening package, the resume
 * strip, the Latest heading, the story river and the footer.
 */
internal fun homeFeedRows(
    items: List<FeedItem?>,
    resume: ResumeEntry?,
    showAllRead: Boolean,
    includeCarousel: Boolean
): List<FeedRow> {
    val openingCount = if (includeCarousel) minOf(items.size, FEATURED_ITEM_COUNT) else 0
    val opening = items.take(openingCount)
    val rows = mutableListOf<FeedRow>(FeedRow.Pills)
    if (showAllRead) {
        rows += FeedRow.AllRead
    } else if (items.isEmpty()) {
        rows += FeedRow.Empty
    }
    if (opening.isNotEmpty()) rows += FeedRow.Carousel(opening.filterNotNull())
    val openingIds = opening.mapNotNull { it?.article?.id }.toSet()
    if (resume != null && resume.article.id !in openingIds) {
        rows += FeedRow.Resume(resume)
    }
    if (includeCarousel) {
        rows += FeedRow.MoreStories(visible = items.size > openingCount)
    }
    for (index in openingCount until items.size) {
        if (resume != null && items[index]?.article?.id == resume.article.id) continue
        rows += items[index].toStoryRow(index)
    }
    rows += FeedRow.Footer
    return rows
}

/** The source feed list: the opening package, the story river and the footer. */
internal fun sourceFeedRows(items: List<FeedItem?>, showEmpty: Boolean): List<FeedRow> {
    val openingCount = minOf(items.size, FEATURED_ITEM_COUNT)
    val rows = mutableListOf<FeedRow>()
    if (showEmpty) rows += FeedRow.Empty
    if (openingCount > 0) {
        rows += FeedRow.Carousel(items.take(openingCount).filterNotNull())
    }
    for (index in openingCount until items.size) {
        rows += items[index].toStoryRow(index)
    }
    rows += FeedRow.Footer
    return rows
}

private fun FeedItem?.toStoryRow(index: Int): FeedRow = this?.let {
    FeedRow.Story(it.article.id, index)
} ?: FeedRow.Placeholder(index)

/** Maps a paging snapshot index to its composed row index. */
internal fun snapshotRows(rows: List<FeedRow>): Map<Int, Int> {
    val result = mutableMapOf<Int, Int>()
    rows.forEachIndexed { rowIndex, row ->
        when (row) {
            is FeedRow.Story -> result[row.snapshotIndex] = rowIndex
            is FeedRow.Placeholder -> result[row.snapshotIndex] = rowIndex
            is FeedRow.Carousel -> row.stories.indices.forEach { result[it] = rowIndex }
            else -> Unit
        }
    }
    return result
}
