package xyz.navinda.ceylonnews.data.paging

/** The window after which a cached article is refreshed. */
object Freshness {
    const val ARTICLE_MILLIS = 60 * 60 * 1000L

    fun isStale(lastRefreshedAt: Long?, nowMillis: Long, windowMillis: Long): Boolean =
        lastRefreshedAt == null || nowMillis - lastRefreshedAt > windowMillis
}
