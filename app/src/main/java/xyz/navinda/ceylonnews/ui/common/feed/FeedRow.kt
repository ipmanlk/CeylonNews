package xyz.navinda.ceylonnews.ui.common.feed

import xyz.navinda.ceylonnews.data.model.FeedItem
import xyz.navinda.ceylonnews.data.model.ResumeEntry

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

    /** The featured carousel band. */
    data class Carousel(val stories: List<FeedItem>) : FeedRow {
        override val key: String = "featured-carousel"
    }

    /** A feed card from the featured or the compact band. */
    data class Story(val articleId: String, val snapshotIndex: Int, val featured: Boolean) :
        FeedRow {
        override val key: String = articleId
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
 * The home list: pills, the resume row, the all-read state, the featured band,
 * the more-stories title, the compact band and the footer.
 */
internal fun homeFeedRows(
    items: List<FeedItem>,
    resume: ResumeEntry?,
    showAllRead: Boolean,
    includeCarousel: Boolean
): List<FeedRow> {
    val sections = splitFeedItems(items, includeCarousel)
    val rows = mutableListOf<FeedRow>(FeedRow.Pills)
    resume?.let { rows += FeedRow.Resume(it) }
    if (showAllRead) {
        rows += FeedRow.AllRead
    } else if (items.isEmpty()) {
        rows += FeedRow.Empty
    }
    rows += storyRows(items, sections, withMoreStoriesTitle = true)
    return rows
}

/** The source feed list: the empty state, the featured band and the footer. */
internal fun sourceFeedRows(items: List<FeedItem>, showEmpty: Boolean): List<FeedRow> {
    val sections = splitFeedItems(items, includeCarousel = true)
    val rows = mutableListOf<FeedRow>()
    if (showEmpty) rows += FeedRow.Empty
    rows += storyRows(items, sections, withMoreStoriesTitle = false)
    return rows
}

private fun storyRows(
    items: List<FeedItem>,
    sections: FeedSections,
    withMoreStoriesTitle: Boolean
): List<FeedRow> {
    val rows = mutableListOf<FeedRow>()
    if (sections.carousel.isNotEmpty()) rows += FeedRow.Carousel(sections.carousel)
    repeat(sections.featured.size) { i ->
        val index = sections.featuredStart + i
        rows += FeedRow.Story(items[index].article.id, index, featured = true)
    }
    if (withMoreStoriesTitle) {
        rows += FeedRow.MoreStories(visible = sections.moreCount > 0)
    }
    repeat(sections.moreCount) { i ->
        val index = sections.moreStart + i
        rows += FeedRow.Story(items[index].article.id, index, featured = false)
    }
    rows += FeedRow.Footer
    return rows
}
