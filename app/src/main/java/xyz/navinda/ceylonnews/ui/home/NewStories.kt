package xyz.navinda.ceylonnews.ui.home



/**
 * Watches the feed for rows that appeared above where the reader is looking. It
 * remembers the top row while the reader is at the top, and counts how many rows
 * were inserted above it once a refresh adds newer items.
 */
class NewStoriesTracker {
    private var baselineTopId: String? = null
    private var lastTopId: String? = null

    var count: Int = 0
        private set

    val visible: Boolean get() = count > 0

    /**
     * Recomputes the count from the current top row and scroll position. The
     * row search runs only when the top row actually changed, so ordinary
     * scrolling does not walk the snapshot on every first-visible change.
     */
    fun onSnapshot(
        topId: String?,
        firstVisibleIndex: Int,
        indexOfId: (String) -> Int,
        isLiveRow: (Int) -> Boolean = { true }
    ) {
        if (firstVisibleIndex == 0) {
            baselineTopId = topId
            lastTopId = topId
            count = 0
            return
        }
        val baseline = baselineTopId ?: return
        if (topId == null || topId == baseline || topId == lastTopId) return

        // The old top row's new position is the number of rows inserted above it.
        lastTopId = topId
        val baselineIndex = indexOfId(baseline).coerceAtLeast(0)
        count = (0 until baselineIndex).count(isLiveRow)
    }

    /** Clears the count once the reader has seen the new rows. */
    fun clear() {
        count = 0
    }
}
