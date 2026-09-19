package xyz.navinda.ceylonnews.data.paging

/**
 * The windows after which a cached list or article is refreshed. They live in
 * one place so the feed, the article and the source list cannot drift apart.
 */
object Freshness {
    const val FEED_MILLIS = 10 * 60 * 1000L
    const val ARTICLE_MILLIS = 60 * 60 * 1000L
    const val SOURCES_MILLIS = 24 * 60 * 60 * 1000L

    fun isStale(lastRefreshedAt: Long?, nowMillis: Long, windowMillis: Long): Boolean =
        lastRefreshedAt == null || nowMillis - lastRefreshedAt > windowMillis
}
